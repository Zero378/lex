package dev.lex.remote

import java.io.IOException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

// Never turn a refused request or a trust failure into a new login.
internal fun transportLost(e: Exception): Boolean =
    e is IOException && generateSequence<Throwable>(e) { it.cause }.none {
        it is Link.Rejected || it is SSLHandshakeException || it is CertificateException || it is SSLPeerUnverifiedException
    }

internal fun retryDelay(attempt: Int): Long? = if (attempt in 0..3) 800L shl attempt else null

internal fun Routes.targets(pc: Pc, mode: String): List<Target> = when (mode) {
    "Internet", "Relay" -> buildList {
        if (mode == "Internet" && pc.direct.isNotBlank()) add(endpoint(pc.direct, 47832, "Direct"))
        if (pc.relay.isNotBlank() && pc.ticket.isNotBlank()) add(endpoint(pc.relay, 443, "Relayed", pc.ticket))
    }
    else -> pc.hosts.distinct().map { Target(it, pc.port, "Local") }
}
