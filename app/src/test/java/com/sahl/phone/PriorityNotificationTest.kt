package com.sahl.phone

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class PriorityNotificationTest {

    private val whitelistedTags = setOf(
        "LinearLayout",
        "FrameLayout",
        "RelativeLayout",
        "TextView",
        "ImageView",
    )

    private fun parseXml(relative: String): Element {
        val file = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .flatMap { sequenceOf(File(it, relative), File(it, "app/$relative")) }
            .firstOrNull { it.isFile } ?: error("Cannot locate $relative")
        val factory = DocumentBuilderFactory.newInstance()
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        factory.isExpandEntityReferences = false
        return factory.newDocumentBuilder().parse(file).documentElement
    }

    private fun assertWhitelistedLayout(relative: String) {
        val root = parseXml(relative)
        fun walk(el: Element) {
            assertTrue("Disallowed tag <${el.tagName}> in $relative", el.tagName in whitelistedTags)
            val attrs = el.attributes
            for (i in 0 until attrs.length) {
                val name = attrs.item(i).nodeName
                assertFalse("Disallowed app: attribute '$name' in $relative", name.startsWith("app:"))
            }
            val children = el.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i)
                if (node is Element) walk(node)
            }
        }
        walk(root)
    }

    @Test
    fun drawablesDeclareExplicitRectangleAndAngleZero() {
        listOf(
            "src/main/res/drawable/bg_sahl_notif_amber.xml",
            "src/main/res/drawable/bg_sahl_notif_urgent.xml",
        ).forEach { path ->
            val shape = parseXml(path)
            assertEquals("shape", shape.tagName)
            assertEquals("rectangle", shape.getAttribute("android:shape"))
            val gradient = shape.getElementsByTagName("gradient").item(0) as Element
            assertEquals("0", gradient.getAttribute("android:angle"))
        }
    }

    @Test
    fun layoutsUseOnlyWhitelistedPlatformTags() {
        listOf(
            "src/main/res/layout/notif_missed_compact.xml",
            "src/main/res/layout/notif_missed_expanded.xml",
            "src/main/res/layout/notif_no_answer_compact.xml",
            "src/main/res/layout/notif_no_answer_expanded.xml",
        ).forEach(::assertWhitelistedLayout)
    }

    @Test
    fun tierAccentColorsMatchSpec() {
        assertEquals(0xFFF5C84C.toInt(), SahlNotif.AMBER)
        assertEquals(0xFFD94B4B.toInt(), SahlNotif.URGENT)
    }

    @Test
    fun missedHeroAndSubtitleFormattingNeverPrefixCallerName() {
        val savedHero = Missed.formatHero("أحمد علي", "+97455551234", "رقم خاص")
        assertEquals("أحمد علي", savedHero)
        assertFalse(savedHero.startsWith("Missed call from"))
        assertFalse(savedHero.startsWith("مكالمة فائتة من"))

        assertEquals("+97455551234", Missed.formatSubtitle("أحمد علي", "+97455551234", "Tap to call back"))
        assertEquals("+97455551234", Missed.formatHero(null, "+97455551234", "Private number"))
        assertEquals("Tap to call back", Missed.formatSubtitle(null, "+97455551234", "Tap to call back"))
        assertEquals("Private number", Missed.formatHero(null, "", "Private number"))
    }
}
