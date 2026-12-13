package dev.lex.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONArray
import org.json.JSONObject
import java.net.*
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.spec.ECGenParameterSpec
import java.util.Collections
import javax.net.ssl.SSLException
import kotlinx.coroutines.*

data class Pc(val pin: String, val name: String, val hosts: List<String>, val port: Int = 47831,
              val direct: String = "", val relay: String = "", val ticket: String = "") {
    // Discovery suggests an address only. The TLS connection still checks the saved certificate.
    fun prefer(seen: Nearby?): Pc = if (seen == null || pin.isBlank() || seen.pin != pin) this
        else copy(hosts = (listOf(seen.host) + hosts).distinct().take(32))

    fun json() = JSONObject().put("pin", pin).put("name", name).put("hosts", JSONArray(hosts))
        .put("port", port).put("direct", direct).put("relay", relay).put("ticket", ticket)
    companion object {
        fun read(o: JSONObject) = Pc(o.getString("pin"), o.getString("name"), o.getJSONArray("hosts").strings(),
            o.optInt("port", 47831), o.optString("direct"), o.optString("relay"), o.optString("ticket"))
    }
}
fun JSONArray.strings() = List(length()) { getString(it) }
data class Nearby(val name: String, val host: String, val pin: String)
data class Target(val host: String, val port: Int, val route: String, val ticket: String? = null)
data class Session(val pc: Pc, val target: Target, val key: KeyPair, val id: String,
                   val paged: Boolean = false, val video: Boolean = false)

object Identity {
    @Synchronized fun get(): KeyPair {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val alias = "lex.phone.v1"
        if (store.containsAlias(alias)) return KeyPair(store.getCertificate(alias).publicKey, store.getKey(alias, null) as java.security.PrivateKey)
        val g = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
        g.initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256).build())
        return g.generateKeyPair()
    }
}

class Routes(context: Context) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private fun wifi(): List<Network> = cm.allNetworks.filter { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }

    fun endpoint(value: String, defaultPort: Int, route: String, ticket: String? = null): Target {
        val uri = URI("tcp://" + value.trim())
        require(uri.host != null && uri.userInfo == null && uri.path.isNullOrEmpty() && uri.query == null && uri.fragment == null) { "Enter a hostname or IP address and optional port" }
        val port = if (uri.port == -1) defaultPort else uri.port
        require(port in 1..65535) { "Invalid port" }
        return Target(uri.host.removeSurrounding("[", "]"), port, route, ticket)
    }

    fun dial(t: Target, pin: String?, pairing: Boolean = false): Link {
        // Explicit Wi-Fi binding works when Android keeps mobile data as its validated default.
        // The ordinary socket also reaches tethered clients when the phone provides the hotspot.
        val networks: List<Network?> = if (t.route == "Local") wifi() + listOf(null) else listOf(null)
        var last: Exception = SocketException("No route to PC")
        for (network in networks) {
            val addresses = try { network?.getAllByName(t.host) ?: InetAddress.getAllByName(t.host) }
                catch (e: UnknownHostException) { last = e; continue }
            for (address in addresses) {
                val socket = network?.socketFactory?.createSocket() ?: Socket()
                try {
                    socket.connect(InetSocketAddress(address, t.port), 3000)
                    return Link.connect(socket, t.host, t.port, pin, t.ticket, pairing)
                } catch (e: Exception) {
                    socket.close()
                    if (e is SSLException) throw e
                    last = e
                }
            }
        }
        throw last
    }

    fun lane(session: Session, lane: String): Link =
        Link.openLane({ dial(session.target, session.pc.pin) }, session.key, lane, session.id)

    suspend fun discover(): List<Nearby> = coroutineScope {
        val broadcast = Collections.list(NetworkInterface.getNetworkInterfaces()).filter { it.isUp && !it.isLoopback }
            .flatMap { n -> n.interfaceAddresses.mapNotNull { it.broadcast } }
        (wifi() + listOf(null)).map { network ->
            async(Dispatchers.IO) {
                val found = mutableListOf<Nearby>()
                runCatching {
                    DatagramSocket().use { sock ->
                        network?.bindSocket(sock)
                        sock.broadcast = true
                        val gateways = network?.let { cm.getLinkProperties(it)?.routes?.mapNotNull { r -> r.gateway as? Inet4Address } }.orEmpty()
                        val query = "LEX DISCOVER 1".toByteArray()
                        (broadcast + gateways + InetAddress.getByName("255.255.255.255")).distinct().forEach {
                            runCatching { sock.send(DatagramPacket(query, query.size, it, 47830)) }
                        }
                        val until = android.os.SystemClock.elapsedRealtime() + 1350
                        while (android.os.SystemClock.elapsedRealtime() < until) {
                            sock.soTimeout = (until - android.os.SystemClock.elapsedRealtime()).toInt().coerceAtLeast(1)
                            val p = DatagramPacket(ByteArray(1024), 1024)
                            try { sock.receive(p) } catch (_: SocketTimeoutException) { break }
                            val m = runCatching { JSONObject(String(p.data, 0, p.length, Charsets.UTF_8)) }.getOrNull() ?: continue
                            val pin = m.optString("pin")
                            if (m.optString("app") == "lex" && m.optInt("v") == 1 && pin.matches(Regex("[0-9a-f]{64}")))
                                found += Nearby(m.optString("name", "PC").take(80), p.address.hostAddress!!, pin)
                        }
                    }
                }
                found
            }
        }.awaitAll().flatten().distinctBy { it.host }
    }
}
