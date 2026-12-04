package it.fabiodalez.incitta.debug

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Quando la build di debug chiede ACCESS_LOCAL_NETWORK: solo se l'API è sulla rete locale. */
class LocalNetworkHostTest {
    @Test fun emulatorHostAndPrivateAddressesAreLocal() {
        assertTrue(isLocalNetworkUrl("http://10.0.2.2:8095/api/v1/"))
        assertTrue(isLocalNetworkUrl("http://192.168.1.20:8000/api/v1/"))
        assertTrue(isLocalNetworkUrl("http://172.16.0.5/api/v1/"))
        assertTrue(isLocalNetworkUrl("http://172.31.255.255/api/v1/"))
        assertTrue(isLocalNetworkUrl("http://169.254.10.1/api/v1/"))
        assertTrue(isLocalNetworkUrl("http://mac-di-fabio.local:8000/api/v1/"))
        assertTrue(isLocalNetworkUrl("http://[fd12:3456::1]:8000/api/v1/"))
        assertTrue(isLocalNetworkUrl("http://[fe80::1]:8000/api/v1/"))
    }

    @Test fun productionLoopbackAndPublicAddressesAreNotLocal() {
        assertFalse(isLocalNetworkUrl("https://eventi.fabiodalez.it/api/v1/"))
        assertFalse(isLocalNetworkUrl("http://127.0.0.1:8000/api/v1/"))
        assertFalse(isLocalNetworkUrl("http://[::1]:8000/api/v1/"))
        assertFalse(isLocalNetworkUrl("http://172.32.0.1/api/v1/"))
        assertFalse(isLocalNetworkUrl("http://11.0.0.1/api/v1/"))
        assertFalse(isLocalNetworkUrl("http://10.0.2.256/api/v1/"))
        assertFalse(isLocalNetworkUrl("http://[2001:db8::1]/api/v1/"))
        assertFalse(isLocalNetworkUrl("http://localhost.example/api/v1/"))
        assertFalse(isLocalNetworkUrl("non è un url"))
    }
}
