package com.kotaksempit.laras.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import com.kotaksempit.laras.protocol.CasioUuid
import com.kotaksempit.laras.protocol.Cls
import com.kotaksempit.laras.protocol.ONLY_UNASKED
import com.kotaksempit.laras.protocol.UNASKED
import com.kotaksempit.laras.protocol.MAX_WRITE
import com.kotaksempit.laras.sync.BulkIo
import com.kotaksempit.laras.sync.BulkPacket
import com.kotaksempit.laras.sync.WatchError
import com.kotaksempit.laras.sync.WatchLink
import com.kotaksempit.laras.sync.WatchTimeout
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

private const val REQUEST_TIMEOUT_MS = 10_000L
private const val CONNECT_TIMEOUT_MS = 20_000L
private const val BOND_TIMEOUT_MS = 30_000L // the system may be asking the user
private const val GATT_INSUFFICIENT_AUTHENTICATION = 5
private const val ENDED_BY_WATCH = 0x13 // HCI: remote user terminated connection

/**
 * [WatchLink] over a GATT connection: one request in flight, reads via `002c` answered by notifications
 * on `002d`, writes to `002d` with response (protocol §1.6). Keepalive events are answered internally.
 */
@SuppressLint("MissingPermission")
class GattWatchLink(
    private val context: Context,
    private val device: BluetoothDevice,
    private val tag: String,
) : WatchLink {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val notifications = Channel<ByteArray>(Channel.UNLIMITED)
    private var gatt: BluetoothGatt? = null
    private var connected = CompletableDeferred<Unit>()
    private var discovered = CompletableDeferred<Int>()
    private var op: CompletableDeferred<Int>? = null
    /** Notifications of the bulk transfer under way, if any. */
    @Volatile private var bulk: Channel<BulkPacket>? = null
    private lateinit var request: BluetoothGattCharacteristic
    private lateinit var features: BluetoothGattCharacteristic

    private val _isConnected = MutableStateFlow(false)
    override val isConnected: StateFlow<Boolean> = _isConnected

    @Volatile override var endedByWatch = false
        private set

    private val said = Channel<ByteArray>(Channel.UNLIMITED)
    override val events: Flow<ByteArray> = said.receiveAsFlow()

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            PacketLog.note("gatt state=$newState status=$status", tag)
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                _isConnected.value = true
                connected.complete(Unit)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                endedByWatch = status == ENDED_BY_WATCH
                _isConnected.value = false
                val e = IOException("disconnected (status $status)")
                connected.completeExceptionally(e)
                discovered.completeExceptionally(e)
                op?.completeExceptionally(e)
                bulk?.close(e)
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            discovered.complete(status)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            op?.complete(status)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            op?.complete(status)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            val reply = c.uuid == CasioUuid.BULK_REQUEST
            if (reply || c.uuid == CasioUuid.BULK_DATA) {
                // Sizes only: the contents include personal details of the wearer.
                PacketLog.note("bulk <- ${if (reply) "reply" else "data"}, ${value.size} bytes", tag)
                bulk?.trySend(BulkPacket(reply, value))
                return
            }
            if (c.uuid != CasioUuid.ALL_FEATURES || value.isEmpty()) return
            PacketLog.add(outgoing = false, value, tag)
            val cls = value[0].toInt() and 0xFF
            when {
                cls == Cls.CONN_CHECK && value.getOrNull(1)?.toInt() == 0 ->
                    scope.launch { runCatching { write(byteArrayOf(Cls.CONN_CHECK.toByte(), 1)) } }
                cls == Cls.SDM && value.getOrNull(1)?.toInt() == 2 ->
                    scope.launch { runCatching { write(byteArrayOf(Cls.LINK_LOSS.toByte(), 1)) } }
                else -> {
                    if (cls in UNASKED) said.trySend(value)
                    if (cls !in ONLY_UNASKED) notifications.trySend(value)
                }
            }
        }
    }

    /** Connects, discovers the Casio service and enables notifications. With [autoConnect], waits indefinitely. */
    override suspend fun connect(autoConnect: Boolean) {
        PacketLog.note("connect ${device.address} auto=$autoConnect", tag)
        @Suppress("DEPRECATION") // still the API for a central-side LE connection
        val g = device.connectGatt(context, autoConnect, callback, BluetoothDevice.TRANSPORT_LE)
        gatt = g
        if (autoConnect) connected.await() else withTimeout(CONNECT_TIMEOUT_MS) { connected.await() }
        check(g.discoverServices()) { "discoverServices refused" }
        withTimeout(REQUEST_TIMEOUT_MS) { discovered.await() }
        val service = g.getService(CasioUuid.SERVICE) ?: error("Casio service not found")
        request = service.getCharacteristic(CasioUuid.READ_REQUEST) ?: error("002c not found")
        features = service.getCharacteristic(CasioUuid.ALL_FEATURES) ?: error("002d not found")
        setNotifications(features, on = true)
    }

    private suspend fun setNotifications(c: BluetoothGattCharacteristic, on: Boolean) {
        val ccc = c.getDescriptor(CasioUuid.CCC) ?: error("CCC not found on ${c.uuid}")
        val value = if (on) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
        mutex.withLock {
            val g = gatt ?: throw IOException("closed")
            g.setCharacteristicNotification(c, on)
            val status = gattOp { g.writeDescriptor(ccc, value) }
            check(status == BluetoothGatt.GATT_SUCCESS) { "CCC write failed: $status" }
        }
    }

    override suspend fun read(cls: Int, vararg args: Int): ByteArray = mutex.withLock {
        while (notifications.tryReceive().isSuccess) { /* drop stale events */ }
        val req = (listOf(cls) + args.toList()).map { it.toByte() }.toByteArray()
        PacketLog.add(outgoing = true, req, tag)
        val status = gattOp { gatt!!.writeCharacteristic(request, req, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) }
        check(status == BluetoothGatt.GATT_SUCCESS) { "read request failed: $status" }
        val reply = withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
            var v: ByteArray
            do {
                v = notifications.receive()
                val c = v[0].toInt() and 0xFF
            } while (c != cls && c != Cls.ERROR)
            v
        } ?: throw WatchTimeout()
        if ((reply[0].toInt() and 0xFF) == Cls.ERROR) throw WatchError(reply.getOrNull(1)?.toInt()?.and(0xFF) ?: -1)
        reply.copyOfRange(1, reply.size)
    }

    override suspend fun write(value: ByteArray) {
        require(value.size <= MAX_WRITE) { "write of ${value.size} bytes exceeds $MAX_WRITE" }
        mutex.withLock {
            PacketLog.add(outgoing = true, value, tag)
            var status = writeFeatures(value)
            if (status == GATT_INSUFFICIENT_AUTHENTICATION && ensureBonded()) status = writeFeatures(value)
            if (status != BluetoothGatt.GATT_SUCCESS) throw WatchError(status)
        }
    }

    /** Does not keep others from the connection while it waits, as the watch may have something to ask itself. */
    override suspend fun ask(value: ByteArray, withinMs: Long): ByteArray {
        while (notifications.tryReceive().isSuccess) { /* drop stale events */ }
        write(value)
        val reply = withTimeoutOrNull(withinMs) {
            coroutineScope {
                val lost = launch {
                    _isConnected.first { !it }
                    throw IOException("disconnected")
                }
                var v: ByteArray
                do {
                    v = notifications.receive()
                } while (v[0] != value[0] && (v[0].toInt() and 0xFF) != Cls.ERROR)
                lost.cancel()
                v
            }
        } ?: throw WatchTimeout()
        if ((reply[0].toInt() and 0xFF) == Cls.ERROR) throw WatchError(reply.getOrNull(1)?.toInt()?.and(0xFF) ?: -1)
        return reply.copyOfRange(1, reply.size)
    }

    override suspend fun <T> bulk(replies: Boolean, block: suspend BulkIo.() -> T): T {
        val service = gatt?.getService(CasioUuid.SERVICE) ?: throw IOException("not connected")
        val request = service.getCharacteristic(CasioUuid.BULK_REQUEST) ?: error("0023 not found")
        val data = service.getCharacteristic(CasioUuid.BULK_DATA) ?: error("0024 not found")
        val packets = Channel<BulkPacket>(Channel.UNLIMITED)
        bulk = packets
        if (!_isConnected.value) packets.close(IOException("not connected")) // dropped before it could be told
        val io = object : BulkIo {
            override suspend fun request(value: ByteArray) {
                PacketLog.add(outgoing = true, value, "$tag bulk")
                val status = mutex.withLock {
                    val g = gatt ?: throw IOException("closed")
                    gattOp { g.writeCharacteristic(request, value, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) }
                }
                if (status != BluetoothGatt.GATT_SUCCESS) throw WatchError(status)
            }

            override suspend fun send(value: ByteArray) {
                PacketLog.add(outgoing = true, value, "$tag bulk data")
                val status = mutex.withLock {
                    val g = gatt ?: throw IOException("closed")
                    gattOp { g.writeCharacteristic(data, value, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) }
                }
                if (status != BluetoothGatt.GATT_SUCCESS) throw WatchError(status)
            }

            override suspend fun next(): BulkPacket = packets.receive()
        }
        try {
            if (replies) setNotifications(request, on = true)
            setNotifications(data, on = true)
            return io.block()
        } finally {
            withContext(NonCancellable) {
                // The watch forgets these when the link drops, so failing here is harmless.
                if (replies) runCatching { setNotifications(request, on = false) }
                runCatching { setNotifications(data, on = false) }
            }
            bulk = null
        }
    }

    override suspend fun message(piece: ByteArray) {
        val c = gatt?.getService(CasioUuid.SERVICE)?.getCharacteristic(CasioUuid.MESSAGES) ?: throw IOException("0030 not found")
        PacketLog.note("message -> ${piece.size} bytes", tag) // never what it says
        val status = mutex.withLock {
            val g = gatt ?: throw IOException("closed")
            gattOp { g.writeCharacteristic(c, piece, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) }
        }
        if (status != BluetoothGatt.GATT_SUCCESS) throw WatchError(status)
    }

    override fun close() {
        PacketLog.note("close", tag)
        gatt?.close()
        gatt = null
        _isConnected.value = false
        op?.completeExceptionally(IOException("closed"))
        bulk?.close(IOException("closed"))
        scope.cancel()
    }

    private suspend fun writeFeatures(value: ByteArray): Int =
        gattOp { gatt!!.writeCharacteristic(features, value, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) }

    /** Runs one GATT operation and waits for its callback status. Caller holds [mutex]. */
    private suspend fun gattOp(start: () -> Int): Int {
        if (!_isConnected.value) throw IOException("not connected")
        val d = CompletableDeferred<Int>()
        op = d
        val started = start()
        if (started != BluetoothStatusCodes.SUCCESS) {
            op = null
            throw IOException("gatt operation not started: $started")
        }
        return try {
            withTimeoutOrNull(REQUEST_TIMEOUT_MS) { d.await() } ?: throw WatchTimeout()
        } finally {
            op = null
        }
    }

    override suspend fun ensureBonded(): Boolean {
        PacketLog.note("bonding", tag)
        if (device.bondState == BluetoothDevice.BOND_BONDED) return true
        val bonded = CompletableDeferred<Boolean>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)?.address != device.address) return
                when (i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1)) {
                    BluetoothDevice.BOND_BONDED -> bonded.complete(true)
                    BluetoothDevice.BOND_NONE -> bonded.complete(false)
                }
            }
        }
        context.registerReceiver(receiver, IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED), Context.RECEIVER_EXPORTED)
        return try {
            device.createBond() && (withTimeoutOrNull(BOND_TIMEOUT_MS) { bonded.await() } ?: false)
        } finally {
            context.unregisterReceiver(receiver)
        }
    }
}
