package com.miunlock.app.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CorruptedStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    /** Телефон вимкнувся посеред запису: без обробника помилка поверталася б за кожного запуску. */
    @Test
    fun `пошкоджене сховище починається з порожнього й далі працює`() = runBlocking {
        val file = File(folder.root, "broken.preferences_pb").apply { writeBytes(ByteArray(64) { 0xFF.toByte() }) }
        val store = PreferenceDataStoreFactory.create(corruptionHandler = startOver("тест")) { file }
        assertTrue(store.data.first().asMap().isEmpty())
        val key = booleanPreferencesKey("alive")
        store.edit { it[key] = true }
        assertEquals(true, store.data.first()[key])
    }
}
