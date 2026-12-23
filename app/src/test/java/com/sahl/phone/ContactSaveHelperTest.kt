package com.sahl.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ContactSaveHelperTest {

    @Test
    fun normalizePhone_convertsArabicDigitsAndStripsFormatting() {
        assertEquals("+97455551234", ContactSaveHelper.normalizePhone("  \u200E+974 ٥٥٥٥-١٢٣٤\u200F "))
        assertEquals("0097455551234", ContactSaveHelper.normalizePhone("00974 (5555) 1234"))
        assertEquals("+97455551234", ContactSaveHelper.normalizePhone("+974.5555.1234"))
        assertEquals("0501234567", ContactSaveHelper.normalizePhone("۰۵۰ ۱۲۳ ۴۵۶۷"))
        assertEquals("123456", ContactSaveHelper.normalizePhone("123+456"))
        assertEquals("*123#", ContactSaveHelper.normalizePhone(" *123# "))
        assertEquals("", ContactSaveHelper.normalizePhone("   \u200E\u200F  "))
    }

    @Test
    fun buildCreateNewSpec_usesActionInsertAndContentUriAndNormalizedPhone() {
        val spec = ContactSaveHelper.buildCreateNewSpec("+974 ٥٥٥٥-١٢٣٤", "  Ahmed  ")
        assertEquals(ContactSaveHelper.ACTION_INSERT, spec.action)
        assertEquals(ContactSaveHelper.CONTACTS_CONTENT_URI, spec.dataUri)
        assertNull(spec.mimeType)
        assertEquals("+97455551234", spec.phone)
        assertEquals("Ahmed", spec.name)
    }

    @Test
    fun buildAddToExistingSpec_usesActionInsertOrEditAndItemMimeTypeAndNormalizedPhone() {
        val spec = ContactSaveHelper.buildAddToExistingSpec("00974 (5555) 9999", "  ")
        assertEquals(ContactSaveHelper.ACTION_INSERT_OR_EDIT, spec.action)
        assertNull(spec.dataUri)
        assertEquals(ContactSaveHelper.CONTACTS_CONTENT_ITEM_TYPE, spec.mimeType)
        assertEquals("0097455559999", spec.phone)
        assertNull(spec.name)
    }

    @Test
    fun buildSpecs_handleEmptyNumberAndNullName() {
        val createSpec = ContactSaveHelper.buildCreateNewSpec("", null)
        assertEquals(ContactSaveHelper.ACTION_INSERT, createSpec.action)
        assertEquals("", createSpec.phone)
        assertNull(createSpec.name)

        val editSpec = ContactSaveHelper.buildAddToExistingSpec("  -  ", "Unknown")
        assertEquals(ContactSaveHelper.ACTION_INSERT_OR_EDIT, editSpec.action)
        assertEquals("", editSpec.phone)
        assertEquals("Unknown", editSpec.name)
    }
}
