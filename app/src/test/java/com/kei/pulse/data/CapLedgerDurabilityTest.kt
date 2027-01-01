package com.kei.pulse.data

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The ledger records a package BEFORE the cap is written, so a crash mid-write still leaves a trace. That only holds if
 * the record reaches disk before the write: `apply()` saves later, in the background, and a process that dies first
 * loses it (2.0.5; found in the 2026-12-21 reviews). The fake preferences below lose everything `apply()` would have
 * saved, like a process killed right after.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CapLedgerDurabilityTest {

    /** Preferences where apply() never reaches disk and commit() does. */
    private class DiesBeforeApply : SharedPreferences {
        val disk = mutableMapOf<String, Any?>()

        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            @Suppress("UNCHECKED_CAST") ((disk[key] as Set<String>?)?.toMutableSet() ?: defValues)

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            val pending = mutableMapOf<String, Any?>()
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { pending[key!!] = values?.toSet() }
            override fun commit(): Boolean { disk.putAll(pending); return true }
            override fun apply() = Unit
            override fun putString(key: String?, value: String?) = this
            override fun putInt(key: String?, value: Int) = this
            override fun putLong(key: String?, value: Long) = this
            override fun putFloat(key: String?, value: Float) = this
            override fun putBoolean(key: String?, value: Boolean) = this
            override fun remove(key: String?) = this
            override fun clear() = this
        }

        override fun getAll(): MutableMap<String, *> = disk
        override fun getString(key: String?, defValue: String?) = defValue
        override fun getInt(key: String?, defValue: Int) = defValue
        override fun getLong(key: String?, defValue: Long) = defValue
        override fun getFloat(key: String?, defValue: Float) = defValue
        override fun getBoolean(key: String?, defValue: Boolean) = defValue
        override fun contains(key: String?) = disk.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    }

    private val prefs = DiesBeforeApply()
    private val context = object : ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
    }

    @Test fun `a noted cap is on disk before the cap is written`() {
        CapLedger.note(context, "com.playdigious.loophero")
        assertEquals(setOf("com.playdigious.loophero"), CapLedger.recorded(context))
    }

    @Test fun `noting a second game keeps the first`() {
        CapLedger.note(context, "a.game")
        CapLedger.note(context, "b.game")
        assertTrue(CapLedger.recorded(context).containsAll(setOf("a.game", "b.game")))
    }
}
