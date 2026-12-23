package com.sahl.phone

import org.junit.Assert.*
import org.junit.Test

class UpdaterTest {
    @Test fun comparesVersions() {
        assertTrue(Updater.compareVersions("v1.14", "v1.15")!! < 0)
        assertTrue(Updater.compareVersions("v1.14", "v1.14.1")!! < 0)
        assertEquals(0, Updater.compareVersions("v1.14", "1.14.0"))
        assertEquals(0, Updater.compareVersions("V2.3", "2.3"))
        assertNull(Updater.compareVersions("v1.14-beta", "1.14"))
        assertNull(Updater.compareVersions("", "1.14"))
        assertNull(Updater.compareVersions("1.999999999999999999", "1.14"))
    }

    @Test fun parsesReleaseAndSelectsExpectedAsset() {
        val json = """{"tag_name":"v1.15","body":"# Changes\nBetter calls","assets":[
            {"name":"other.apk","browser_download_url":"https://github.com/AliSherif1309/SahlPhone/releases/download/v1.15/other.apk"},
            {"name":"SahlPhone-v1.15.apk","state":"uploaded","browser_download_url":"https://github.com/AliSherif1309/SahlPhone/releases/download/v1.15/SahlPhone-v1.15.apk"}]}"""
        val r = Updater.parseRelease(json)
        assertEquals("v1.15", r.tag)
        assertTrue(r.apk.endsWith("/SahlPhone-v1.15.apk"))
        assertEquals("https://github.com/AliSherif1309/SahlPhone/releases/tag/v1.15", r.page)
        assertEquals("Better calls", r.notes)
        assertThrows(Exception::class.java) { Updater.parseRelease(json.replace("https://github.com", "http://github.com")) }
        assertThrows(Exception::class.java) { Updater.parseRelease(json.replace("v1.15/SahlPhone-v1.15.apk", "v1.14/SahlPhone-v1.15.apk")) }
        assertThrows(Exception::class.java) { Updater.parseRelease(json.replace("\"tag_name\":\"v1.15\"", "\"tag_name\":\"v1.15\",\"draft\":true")) }
        assertThrows(Exception::class.java) { Updater.parseRelease(json.replace("\"tag_name\":\"v1.15\"", "\"tag_name\":\"v1.15\",\"prerelease\":true")) }
        assertThrows(Exception::class.java) { Updater.parseRelease(json.replace("\"state\":\"uploaded\"", "\"state\":\"starter\"")) }
    }

    @Test fun rejectsUnsafeUrls() {
        val good = "https://github.com/AliSherif1309/SahlPhone/releases/download/v1.15/SahlPhone-v1.15.apk"
        assertTrue(Updater.validAsset(good))
        for (bad in listOf(
            good.replace("https:", "http:"),
            good.replace("github.com", "github.com.evil.test"),
            good.replace("github.com", "user@github.com"),
            good + "?x=1",
            good + "#frag",
            good.replace("v1.15/", "%2e%2e/"),
            good.replace("SahlPhone/releases", "SahlTasks/releases")
        )) {
            assertFalse(bad, Updater.validAsset(bad))
        }
    }

    @Test fun validatesRedirectHosts() {
        assertTrue(Updater.allowedRedirect("https://github.com/AliSherif1309/SahlPhone/releases/download/v1.15/SahlPhone-v1.15.apk"))
        assertTrue(Updater.allowedRedirect("https://release-assets.githubusercontent.com/github-production-release-asset/123/456?se=1"))
        for (bad in listOf(
            "http://release-assets.githubusercontent.com/file.apk",
            "https://release-assets.githubusercontent.com.evil.test/file.apk",
            "https://objects.githubusercontent.com/file.apk",
            "https://github.com:8443/file.apk",
            "https://user@github.com/file.apk",
            "https://release-assets.githubusercontent.com/file.apk#frag"
        )) {
            assertFalse(bad, Updater.allowedRedirect(bad))
        }
    }

    @Test fun throttlesAutomaticChecks() {
        val interval = Updater.INTERVAL
        assertTrue(Updater.due(interval, 0))
        assertFalse(Updater.due(interval, 1))
        assertTrue(Updater.due(interval + 1, 1))
        assertTrue(Updater.due(10, 20))
    }

    @Test fun parsesLatestRedirectFallback() {
        val rel = Updater.parseLatestRedirect("https://github.com/AliSherif1309/SahlPhone/releases/tag/v1.92")
        assertNotNull(rel)
        assertEquals("v1.92", rel!!.tag)
        assertEquals("https://github.com/AliSherif1309/SahlPhone/releases/download/v1.92/SahlPhone-v1.92.apk", rel.apk)
        assertEquals("https://github.com/AliSherif1309/SahlPhone/releases/tag/v1.92", rel.page)
        assertEquals("", rel.notes)

        assertNull(Updater.parseLatestRedirect("http://github.com/AliSherif1309/SahlPhone/releases/tag/v1.92"))
        assertNull(Updater.parseLatestRedirect("https://github.com/AliSherif1309/OtherRepo/releases/tag/v1.92"))
        assertNull(Updater.parseLatestRedirect("https://github.com/AliSherif1309/SahlPhone/releases/tag/v1.92-beta"))
        assertNull(Updater.parseLatestRedirect("https://github.com/AliSherif1309/SahlPhone/releases/tag/v1.92?x=1"))
        assertNull(Updater.parseLatestRedirect("https://github.com/AliSherif1309/SahlPhone/releases/tag/v1.92/extra"))
    }
}
