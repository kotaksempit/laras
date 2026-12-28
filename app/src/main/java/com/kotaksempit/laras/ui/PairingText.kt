package com.kotaksempit.laras.ui

import com.kotaksempit.laras.PairingNews
import com.kotaksempit.laras.service.Paired

/** What there is to say about adding a watch. Nothing once it is added, as the page closes then. */
fun pairingMessage(news: PairingNews): Message? = when (news) {
    PairingNews.Connecting -> Message("connecting…", Sign.Going)
    PairingNews.NotSaved -> Message("the watch could not be saved. try again", Sign.Failed)
    is PairingNews.Done -> when (val p = news.paired) {
        is Paired.Added -> null
        is Paired.Already -> Message("already paired as ${p.name}", Sign.Failed)
        Paired.NoModel -> Message("could not tell which watch this is. try again", Sign.Failed)
    }
}

/** Android found nothing, for the reason [error], or its list was closed. */
fun notFoundMessage(error: String?): Message? =
    if (error == "user_rejected" || error == "canceled") null else Message("no watch found. try again", Sign.Failed)
