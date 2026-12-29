package cn.dami.day
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class RouteTest {
    private val dual=Connection("https://192.168.1.200:8433",Role.CARETWO,"r".repeat(43),"h".repeat(43),
        awayUrl="https://100.64.0.201:8433",awayPin="t".repeat(43))
    private val page=Page(uid(),Role.CARETWO,1,false,emptyList(),emptyList())
    @Test fun dualInviteRoundTripAndRestrictedAddresses() {
        assertEquals(dual,Connection.parse(dual.code()))
        assertFalse(dual.toString().contains(dual.token))
        for(bad in listOf("http://100.65.1.2:8433","https://100.128.3.2:8433","https://100.64.3.7:8433#extra",
                "https://100.64.4.5:443","https://10.10.5.2:8433","https://100.64.3.7:8433/"))
            assertThrows(Message::class.java){ Connection.parse(dual.copy(awayUrl=bad).code()) }
        assertThrows(Message::class.java){Connection.parse(dual.copy(awayPin="").code())}
        assertThrows(Message::class.java){Connection.parse(dual.copy(pin="").code())}
        assertThrows(Message::class.java){Connection.parse(dual.copy(url="https://example.org:8433").code())}
        val legacy=Connection("https://example.org",Role.VIEWER,"x".repeat(43),"")
        assertEquals(legacy,Connection.parse(legacy.code()))
    }
    @Test fun mobileOnlyUsesPrivateAwayRouteOrStopsLocally() {
        val routes=mutableListOf<String>()
        val res=FamilyApi.contact(dual,true,false){r->
            assertEquals(dual.awayPin,r.pin)
            routes.add(r.url);page
        }
        assertTrue(res.second)
        val local=dual.routes(false).first()
        assertTrue(local.homeOnly)
        val err=assertThrows(Message::class.java){
            FamilyApi.contact(local,true,false){routes.add(it.url);page}
        }
        assertTrue(err.userText.contains("Wi-Fi"))
        assertEquals(listOf(dual.awayUrl),routes)
        val addresses=mutableListOf<String>()
        assertThrows(Message::class.java){
            FamilyApi.contact(dual,true,false){addresses.add(it.url);throw IOException()}
        }
        assertEquals(listOf(dual.awayUrl),addresses)
    }
    @Test fun fallbackOnTimeoutOrWrongNetworkButNeverOnAnIdentityError() {
        for(e in listOf(IOException(),WrongCertificate())) {
            val history=mutableListOf<String>()
            val result=FamilyApi.contact(dual,false,true) {r->
                history.add(r.url)
                if(r.url==dual.awayUrl)throw e
                assertEquals(dual.pin,r.pin)
                assertEquals(dual.token,r.token)
                page
            }
            assertFalse(result.second)
            assertEquals(listOf(dual.awayUrl,dual.url),history)
        }
        var tries=0
        assertThrows(Message::class.java){
            FamilyApi.contact(dual,false,false){tries++;throw Message("家庭码已失效")}
        }
        assertEquals(1,tries)
    }
}
