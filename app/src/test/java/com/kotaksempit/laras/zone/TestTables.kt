package com.kotaksempit.laras.zone

import java.io.File

val testTables: CityTables by lazy {
    CityTables.parse(
        File("src/main/assets/casio/dst_city_ht.txt").readText(),
        File("src/main/assets/casio/dst_city_wt.txt").readText(),
    )
}
