package cn.dami.day

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.X509TrustManager

class WrongCertificate:IOException()
class Message(val userText: String): IOException(userText)

data class Connection(val url: String, val role: Role, val token: String, val pin: String, val family: String = "",
                      val awayUrl:String="", val awayPin:String="") {
    val space get() = "$family/${role.code}"
    val dual get() = awayUrl.isNotEmpty()
    val homeOnly get() = !dual && pin.isNotEmpty() && isHome(URI(url).host)
    fun code() = (if(dual) listOf("DM2",url,role.code,token,pin,awayUrl,awayPin)
                    else listOf("DM1",url,role.code,token,pin)).joinToString("|")
    fun routes(awayFirst:Boolean):List<Connection> {
        if(!dual) return listOf(this)
        val home=copy(awayUrl="",awayPin="")
        val mobile=home.copy(url=awayUrl,pin=awayPin)
        return if(awayFirst) listOf(mobile,home) else listOf(home,mobile)
    }
    override fun toString() = "Family(${role.label})"
    companion object {
        private fun ipv4(s:String) = s.split('.').mapNotNull{v->v.toIntOrNull()?.takeIf{it in 0..255 && it.toString()==v}}
            .takeIf{it.size==4 && it.joinToString(".")==s}
        private fun isHome(s:String) = ipv4(s)?.let {
            it[0]==10 || (it[0]==192 && it[1]==168) || (it[0]==172 && it[1] in 16..31)
        }==true
        private fun isPrivateRemote(s:String) = ipv4(s)?.let{ it[0]==100 && it[1] in 64..127 }==true
        fun parse(input: String): Connection {
            try {
                val parts=input.trim().split('|')
                val dual=parts.first()=="DM2"
                require((parts.size==5 && parts[0]=="DM1") || (parts.size==7 && dual))
                val uri=URI(parts[1])
                require(uri.scheme=="https" && uri.host!=null && uri.userInfo==null &&
                    uri.path.isEmpty() && uri.query==null && uri.fragment==null && uri.port in -1..65535)
                val secret=Regex("[A-Za-z0-9_-]{43}")
                require(secret.matches(parts[3]) && (parts[4].isEmpty() || secret.matches(parts[4])))
                val one=Connection(parts[1],requireNotNull(Role.from(parts[2])),parts[3],parts[4])
                if(!dual) return one
                val remote=URI(parts[5])
                require(secret.matches(parts[4]) && secret.matches(parts[6]) && isHome(uri.host) &&
                    remote.host!=null && isPrivateRemote(remote.host) && parts[5]=="https://${remote.host}:8433" &&
                    parts[1]=="https://${uri.host}:8433")
                return one.copy(awayUrl=parts[5],awayPin=parts[6])
            } catch (_:Exception) {throw Message("请粘贴完整的 DM1 或 DM2 家庭码，保留最后的符号。")}
        }
    }
}

/** Keep the bearer credential encrypted with a non-exportable per-install key. */
object Vault {
    private const val alias="dami-family"
    private fun key(): SecretKey {
        val store=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing=store.getKey(alias,null)
        if(existing is SecretKey) return existing
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
            generateKey()
        }
    }
    fun seal(value: String): String {
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        return Base64.getEncoder().encodeToString(cipher.iv+cipher.doFinal(value.toByteArray()))
    }
    fun read(value: String): String {
        val data=Base64.getDecoder().decode(value)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,data,0,12))
        return String(cipher.doFinal(data,12,data.size-12),Charsets.UTF_8)
    }
}

/** A local install may use a single self-signed leaf whose fingerprint came with the invite.
 *  The default Android HTTPS hostname verifier remains enabled (certificate needs an IP SAN).
 */
private class PinnedLeaf(pin: String): X509TrustManager {
    private val expected=Base64.getUrlDecoder().decode(pin)
    override fun getAcceptedIssuers()=emptyArray<X509Certificate>()
    override fun checkClientTrusted(chain: Array<out X509Certificate>?,authType: String?) {
        throw CertificateException("No client auth")
    }
    override fun checkServerTrusted(chain: Array<out X509Certificate>?,authType: String?) {
        val leaf=chain?.firstOrNull() ?: throw CertificateException("Missing certificate")
        val actual=MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
        if(!MessageDigest.isEqual(actual,expected)) throw CertificateException("Wrong server certificate")
        leaf.checkValidity()
    }
}

object FamilyApi {
    fun exchange(c: Connection, changes: Changes, fast: Boolean=false): Page {
        return try { exchangeRoute(c,changes,fast) } catch(_:WrongCertificate) { throw Message("证书校验失败，请确认手机日期，并向家人索取最新家庭码。") }
    }
    // Both destinations and fingerprints come from one invitation. Only retry network
    // errors. Never change identity or skip certificate verification on failover.
    fun routed(c:Connection,changes:Changes,fast:Boolean,mobile:Boolean,preferAway:Boolean):Pair<Page,Boolean> =
        contact(c,mobile,preferAway) { route->exchangeRoute(route,changes,fast,c.dual) }

    internal fun contact(c:Connection,mobile:Boolean,preferAway:Boolean,send:(Connection)->Page):Pair<Page,Boolean> {
        if(c.homeOnly && mobile) throw Message("已离开家庭网络。记录先存在手机，回家连上 Wi-Fi 后会再同步。")
        var certError=false
        for(route in c.routes(mobile || preferAway)) {
            if(mobile && route.homeOnly) continue
            try {
                val page=send(route)
                return page to (route.url==c.awayUrl)
            } catch(e:Message) {throw e}
              catch(_:WrongCertificate) {certError=true}
              catch(_:IOException) { /* try the other permitted address */ }
        }
        if(certError) throw Message("证书校验失败。请核对日期，用自己在电脑上的新码重连。")
        throw Message(when {
            c.dual -> "暂时没连上家里电脑。可检查外出连接，记录先存在手机。"
            c.homeOnly -> "没连上家里电脑。记录先存在手机，回家连上 Wi-Fi 后会再试。"
            else -> "暂时没连上家人，记录先留在手机。"
        })
    }
    private fun exchangeRoute(c:Connection,changes:Changes,fast:Boolean,dual:Boolean=false):Page {
        val http=URI(c.url+"/v1/sync").toURL().openConnection() as HttpsURLConnection
        try {
            if (c.pin.isNotEmpty()) http.sslSocketFactory=SSLContext.getInstance("TLS").apply {
                init(null,arrayOf(PinnedLeaf(c.pin)),null)
            }.socketFactory
            http.instanceFollowRedirects=false
            http.useCaches=false
            http.connectTimeout=if(fast && dual) 1000 else if(fast) 1800 else if(dual || c.homeOnly) 2600 else 6500
            http.readTimeout=if(fast) 1800 else 8500
            http.requestMethod="POST"
            http.doOutput=true
            http.setRequestProperty("Authorization","Bearer "+c.token)
            http.setRequestProperty("Content-Type","application/json")
            val bytes=changes.body(c.family).toString().toByteArray()
            http.setFixedLengthStreamingMode(bytes.size)
            http.outputStream.use { it.write(bytes) }
            when (http.responseCode) {
                200 -> Unit
                401,403 -> throw Message("家庭码已失效或无权操作，请重新连接。")
                409 -> throw Message("家庭版本已变化。先保留本机记录，再用家人给的新码重新连接核对。")
                else -> throw Message("同步暂时失败，记录仍保存在这台手机。")
            }
            val out=ByteArrayOutputStream()
            http.inputStream.use { input ->
                val chunk=ByteArray(8192)
                while(true) {
                    val n=input.read(chunk)
                    if (n<0) break
                    if (n + out.size()>1_600_000) throw IOException("Response too large")
                    out.write(chunk,0,n)
                }
            }
            val page=Page.read(JSONObject(out.toString("UTF-8")))
            if(page.role!=c.role || UUID.fromString(page.family).toString()!=page.family ||
                (c.family.isNotEmpty() && c.family!=page.family) || page.cursor<changes.cursor ||
                (c.family.isNotEmpty() && page.epoch!=changes.epoch) ||
                (page.epoch.isNotEmpty() && UUID.fromString(page.epoch).toString()!=page.epoch) ||
                (page.more && page.cursor==changes.cursor))
                throw Message("家庭码和服务信息不一致。")
            return page
        } catch (_: SSLException) {
            throw WrongCertificate()
        } finally { http.disconnect() }
    }
}
