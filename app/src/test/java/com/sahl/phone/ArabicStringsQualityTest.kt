package com.sahl.phone

import java.io.File
import java.text.Normalizer
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Test
import org.w3c.dom.Element

/** Host JVM checks using the existing JUnit runner and JDK XML parser. */
class ArabicStringsQualityTest {
    private fun resources(locale: String): Map<String, String> {
        val relative = "src/main/res/$locale/strings.xml"
        val file = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .flatMap { sequenceOf(File(it, relative), File(it, "app/$relative")) }
            .firstOrNull { it.isFile } ?: error("Cannot locate $relative")
        val factory = DocumentBuilderFactory.newInstance()
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        val root = factory.newDocumentBuilder().parse(file).documentElement
        check(root.tagName == "resources")
        val result = linkedMapOf<String, String>()
        val nodes = root.getElementsByTagName("string")
        for (i in 0 until nodes.length) {
            val element = nodes.item(i) as Element
            val key = element.getAttribute("name")
            check(key.isNotBlank() && key !in result) { "Invalid or duplicate key: $key" }
            result[key] = element.textContent
        }
        check(result.isNotEmpty())
        return result
    }

    private val format = Regex("""%(?:[0-9]+\$)?[-#+ 0,(<]*[0-9]*(?:\.[0-9]+)?(?:[tT][a-zA-Z]|[a-zA-Z%])""")
    private fun placeholders(value: String) = format.findAll(value).map { it.value }.sorted().toList()

    @Test
    fun keysAndFormatArgumentsMatch() {
        val en = resources("values")
        val ar = resources("values-ar")
        check(en.keys == ar.keys) { "Missing Arabic: ${en.keys - ar.keys}; extra Arabic: ${ar.keys - en.keys}" }
        en.forEach { (key, value) ->
            check(placeholders(value) == placeholders(ar.getValue(key))) { "$key: format argument mismatch" }
        }
    }

    @Test
    fun arabicOrthographyAndPunctuation() {
        val corrections = mapOf(
            "اعدادات" to "إعدادات", "الاعدادات" to "الإعدادات",
            "اشعارات" to "إشعارات", "الاشعارات" to "الإشعارات",
            "اضافة" to "إضافة", "الاضافة" to "الإضافة",
            "الغاء" to "إلغاء", "اغلاق" to "إغلاق", "انشاء" to "إنشاء",
            "ايقاف" to "إيقاف", "اظهار" to "إظهار", "اخفاء" to "إخفاء",
            "اعادة" to "إعادة", "ارسال" to "إرسال", "اذن" to "إذن",
            "امس" to "أمس", "او" to "أو", "اكثر" to "أكثر", "اقل" to "أقل",
            "افضل" to "أفضل", "اسبوع" to "أسبوع", "اخرى" to "أخرى",
            "الي" to "إلى", "حتي" to "حتى", "متي" to "متى",
            "قائمه" to "قائمة", "نسخه" to "نسخة", "مهمه" to "مهمة", "عاده" to "عادة",
            "جاري" to "جارٍ"
        )
        val arabicWord = Regex("""[\p{IsArabic}\p{M}]+""")
        val marks = Regex("""\p{M}+""")
        resources("values-ar").forEach { (key, value) ->
            check(value.isNotBlank()) { "$key: empty translation" }
            check(Normalizer.isNormalized(value, Normalizer.Form.NFC)) { "$key: non-NFC text" }
            val prose = format.replace(value, "")
            if (!Regex("""\p{IsArabic}""").containsMatchIn(prose)) return@forEach
            check(prose.none { it == ',' || it == '?' || it == ';' }) { "$key: use Arabic punctuation" }
            check("..." !in prose) { "$key: use the ellipsis character" }
            arabicWord.findAll(prose).forEach { match ->
                val word = marks.replace(match.value, "")
                check(word !in corrections) { "$key: $word should be ${corrections[word]}" }
            }
        }
    }

    @Test
    fun sharedSahlLabelsStayConsistent() {
        val ar = resources("values-ar")
        mapOf(
            "settings" to "الإعدادات", "theme" to "المظهر", "system" to "افتراضي النظام",
            "light" to "فاتح", "dark" to "داكن", "check_updates" to "التحقق من التحديثات",
            "save" to "حفظ", "cancel" to "إلغاء", "close" to "إغلاق", "union" to "اتحاد سهل"
        ).forEach { (key, expected) ->
            check(ar[key] == expected) { "$key: expected $expected, got ${ar[key]}" }
        }
    }
}
