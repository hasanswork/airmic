package com.lanrhyme.micyou.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A PC the phone has used before.
 *
 * [host] is the name the PC announces on the Wi-Fi. It stays the same when the
 * PC gets a new address, so it is what a saved PC is recognised by. It is empty
 * for a PC that was only ever typed in by address.
 */
data class SavedPc(
    val label: String,
    val host: String,
    val ip: String,
    val port: String
)

/** The list of saved PCs, kept in the app settings. */
object SavedPcStore {
    private const val KEY = "saved_pcs"
    private const val FIELD = '\u001F'
    private const val MAX = 12

    private val settings = SettingsFactory.getSettings()
    private val _pcs = MutableStateFlow(load())
    val pcs: StateFlow<List<SavedPc>> = _pcs.asStateFlow()

    private fun load(): List<SavedPc> =
        settings.getString(KEY, "").lines().mapNotNull { line ->
            val parts = line.split(FIELD)
            if (parts.size != 4 || parts[2].isBlank()) null
            else SavedPc(parts[0], parts[1], parts[2], parts[3])
        }

    private fun clean(text: String) = text.replace(FIELD, ' ').replace('\n', ' ').trim()

    @Synchronized
    private fun store(list: List<SavedPc>) {
        val kept = list.take(MAX)
        settings.putString(KEY, kept.joinToString("\n") {
            listOf(clean(it.label), clean(it.host), clean(it.ip), clean(it.port)).joinToString(FIELD.toString())
        })
        _pcs.value = kept
    }

    /**
     * Saves a PC, or updates the address of one already saved. A PC is matched
     * by its Wi-Fi name first, then by its address.
     */
    @Synchronized
    fun remember(host: String, ip: String, port: String) {
        val cleanIp = ip.trim()
        if (cleanIp.isBlank() || port.isBlank()) return
        val list = _pcs.value.toMutableList()
        var index = if (host.isNotBlank()) list.indexOfFirst { it.host == host } else -1
        if (index < 0) index = list.indexOfFirst { it.ip == cleanIp && it.port == port }
        if (index >= 0) {
            val old = list[index]
            val updated = old.copy(host = host.ifBlank { old.host }, ip = cleanIp, port = port)
            if (updated == old) return
            list[index] = updated
            // The address may have belonged to another saved entry typed in by hand.
            list.removeAll { it !== updated && it.host.isBlank() && it.ip == cleanIp && it.port == port }
        } else {
            list.add(0, SavedPc(label = host.ifBlank { cleanIp }, host = host, ip = cleanIp, port = port))
        }
        store(list)
    }

    @Synchronized
    fun rename(pc: SavedPc, label: String) {
        val name = clean(label).ifBlank { return }
        store(_pcs.value.map { if (it == pc) it.copy(label = name) else it })
    }

    @Synchronized
    fun delete(pc: SavedPc) {
        store(_pcs.value.filterNot { it == pc })
    }
}
