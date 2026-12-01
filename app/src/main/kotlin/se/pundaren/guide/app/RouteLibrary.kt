package se.pundaren.guide.app

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import se.pundaren.guide.truth.api.GeoPoint
import se.pundaren.guide.truth.core.ritning.Fragor
import se.pundaren.guide.truth.core.ritning.Grund
import se.pundaren.guide.truth.core.ritning.Profil
import se.pundaren.guide.truth.core.ritning.RuttBibliotek
import se.pundaren.guide.truth.core.ritning.Slag
import se.pundaren.guide.truth.core.ritning.SparadPost
import java.io.File

/**
 * Favoritlistan för skärmen: sparade rutter, egna genvägar och markeringar att undvika eller
 * föredra. Ligger i appens interna lagring (`ritning/bibliotek.json`), som inte säkerhetskopieras
 * (`allowBackup=false`) och aldrig skickas någonstans. Bara en export som användaren själv väljer
 * lämnar enheten.
 */
class RouteLibrary(file: File, private val log: (String) -> Unit) {
    private val store = RuttBibliotek(file, log = log)
    private val _items = MutableStateFlow(store.all())
    val items: StateFlow<List<SparadPost>> = _items.asStateFlow()

    private fun refresh() { _items.value = store.all() }

    fun add(slag: Slag, namn: String, grund: Grund, line: List<GeoPoint>, profil: Profil, points: List<GeoPoint> = emptyList()): SparadPost? =
        runCatching { store.add(slag, namn, grund, line, profil, points) }
            .onSuccess { log("BIBLIOTEK sparade ${it.slag} ${it.id} (${it.grund}, ${it.linje.size} punkter)") }
            .onFailure { log("FEL när posten skulle sparas: $it") }
            .getOrNull().also { refresh() }

    fun rename(id: String, namn: String) { runCatching { store.rename(id, namn) }.onFailure { log("FEL vid namnbyte: $it") }; refresh() }
    fun setFavorite(id: String, on: Boolean) { runCatching { store.setFavorite(id, on) }.onFailure { log("FEL: $it") }; refresh() }
    fun setActive(id: String, on: Boolean) { runCatching { store.setActive(id, on) }.onFailure { log("FEL: $it") }; refresh() }
    fun delete(id: String) {
        runCatching { store.delete(id) }.onSuccess { log("BIBLIOTEK raderade $id") }.onFailure { log("FEL vid radering: $it") }
        refresh()
    }

    /** Det ruttningen ska ta hänsyn till: aktiva undvik- och föredra-markeringar. */
    fun hansyn(hellreStigar: Boolean): Fragor.Hansyn =
        Fragor.Hansyn(store.active(Slag.UNDVIK), store.active(Slag.FOREDRA), hellreStigar)

    /** Aktiva egna genvägar som ruttningen får använda. */
    fun activeShortcuts(): List<SparadPost> = store.active(Slag.GENVAG)
}
