package com.lyrenne.android.auth

import org.junit.Assert.assertEquals
import org.junit.Test

class SessionCookiesTest {
    @Test
    fun rotatedCookiesReplaceHeldOnesOnly() {
        val merged = Session.mergeCookies(
            "SAPISID=a; __Secure-3PSIDTS=old; SID=s",
            listOf(
                "__Secure-3PSIDTS=new; Path=/; Secure",
                "NEW=x; Path=/",           // never held: ignored
                "SID=; Max-Age=0",          // a deletion: ignored
            ),
        )
        assertEquals("SAPISID=a; __Secure-3PSIDTS=new; SID=s", merged)
    }
}
