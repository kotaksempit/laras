package com.kotaksempit.laras.ui

import com.kotaksempit.laras.GBX
import com.kotaksempit.laras.PairingNews
import com.kotaksempit.laras.service.Paired
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PairingTextTest {
    @Test fun howItWent() {
        assertEquals(Message("connecting…", Sign.Going), pairingMessage(PairingNews.Connecting))
        assertEquals(Message("already paired as MTG-B4000", Sign.Failed), pairingMessage(PairingNews.Done(Paired.Already("MTG-B4000"))))
        assertEquals(Message("could not tell which watch this is. try again", Sign.Failed), pairingMessage(PairingNews.Done(Paired.NoModel)))
        assertEquals(Message("the watch could not be saved. try again", Sign.Failed), pairingMessage(PairingNews.NotSaved))
        assertNull("the page closes", pairingMessage(PairingNews.Done(Paired.Added(GBX))))
    }

    @Test fun closingAndroidsListIsNoFailure() {
        assertNull(notFoundMessage("user_rejected"))
        assertNull(notFoundMessage("canceled"))
        assertEquals(Message("no watch found. try again", Sign.Failed), notFoundMessage("discovery_timeout"))
        assertEquals(Message("no watch found. try again", Sign.Failed), notFoundMessage(null))
    }
}
