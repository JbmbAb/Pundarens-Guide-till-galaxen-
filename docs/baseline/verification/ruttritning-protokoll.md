# Ruttritning och favoriter – protokoll

| Uppgift | Värde |
|---|---|
| Datum | 2026-12-01 (Europe/Stockholm). |
| Gren | `etapp5/ruttritning`, från `main` (`b68b35b`). |
| Ägarens uppdrag | "Gör Alla givna förslag samt möjlighet att spara favorit rutter och genvägar i lista" (2026-12-01). |
| Utförare | Grok Bot. **Ingen oberoende granskning är gjord.** |
| Målenhet | **Inget är provat på surfplattan.** Skärmen, fingret, filväljarna, kartlagren och rösten är bara kompilerade och lintade. |
| Byggmiljö | Linux, JDK 17, Gradle 9.2.1, AGP 9.0.1, Kotlin 2.2.10. |
| Version | `0.8-ruttritning`, versionCode 7. |

Statusreglerna gäller: `ACCEPT` bara med bevis och bara för miljön i kolumnen. **Inget i protokollet blir `ACCEPT`.**

## 1. Funktioner

Allt sparas i appens interna lagring (`filesDir/ritning/bibliotek.json`). Inget laddas upp, ingen molntjänst och inga Google-tjänster används.

| Funktion | Vad den gör | Var |
|---|---|---|
| Frihandsritning | **Rita → Frihand**. Fingret ritar en linje. Med **Fäst mot väg: på** matchas linjen mot vägnätet med Valhallas `trace_route` (kartmatchning). Utan matchning följs linjen exakt som den ritades. Ferrostar guidar längs linjen med svenska beskeden "Följ …" och "Sväng vänster längs …". | `RitPanels.kt`, `DrawnRoutePlanner`, `Fragor.trace`, `EgenRutt.matchParts` |
| Punkter | **Rita → Punkter**. Tryck på kartan för att lägga ut punkter. Valhalla räknar rutten mellan dem till fots, med cykel eller med bil. | `Fragor.route`, `ValhallaRouteProvider.routeRawJson` |
| Egna stigar och genvägar | **Rita → Egen gångväg**. Den ritade linjen sparas som egen genväg. Aktiva genvägar visas streckade i orange. Punktrutter jämför Valhallas restid med och utan varje genväg nära rutten och fogar in genvägen bara om den är snabbare. Rutten blir då `HOPFOGAD` och låst. | `EgenRutt.candidates`, `EgenRutt.stitch` |
| OSM-export | En genväg kan exporteras som en osmChange-fil (`.osc`) med `highway=*` och `source=survey`, utan tid och utan användardata. Filen skickas aldrig någonstans; ägaren väljer själv om den laddas upp till OSM med exempelvis JOSM. | `OsmAndring.kt` |
| Undvik och föredra | **Rita → Undvik** respektive **Föredra**. En linje (eller för Undvik en tryckt punkt, till exempel en bom) sparas som en väg att undvika (röd) eller föredra (grön). Påverkar alla nya rutter så länge den är aktiv. | `Fragor.route`, `Hansyn` |
| GPX | Import (högst 20 MB och 200 000 punkter) och export av sparade rutter och av det egna spåret. Formatet är GPX 1.1. Entiteter löses aldrig upp. | `Gpx.kt` |
| Favoriter | **Favoriter**. En lista med rutter, genvägar och markeringar. Varje post kan namnges, döpas om, stjärnmärkas, slås av och på, raderas (med bekräftelse), öppnas som rutt och exporteras. Stjärnmärkta poster står först, sedan de senast ändrade. Filen skrivs atomärt. En trasig fil flyttas undan som `.trasig-<ms>` och raderas aldrig. | `RuttBibliotek.kt`, `RouteLibrary.kt`, `FavoritesDialog` |

### Ursprung och bevisgrad

Allt som användaren själv ritat eller importerat är **egen observation** och har lägre bevisgrad än kartdatan. Det märks så i förslagskortet och i listan. Statusen är alltid `NOT_VERIFIED`.

| Grund | Etikett |
|---|---|
| `KARTDATA` | Valhallas rutt ur offlinepaketet. |
| `EGEN_RITAD` | Egen ritad linje, inte kontrollerad mot vägnätet. |
| `EGEN_FAST` | Egen linje, kartmatchad. |
| `EGEN_STIG` | Egen stig. |
| `GPX` | Importerad GPX, ursprung `MISSING`. |
| `SPAR` | Enhetens eget spår. |
| `HOPFOGAD` | Kartdata hopfogad med egna stigar. |

Sanningskärnan är oförändrad. Det enda användarnamngivna som når den är målnamnet, via `routeStarted`, som förut.

## 2. Gränser

- **Undvik** är inte en spärr. Linjen blir en korridor på ±15 m som Valhalla får som `exclude_polygons`. Korridorer som täcker en start-, mål- eller mellanpunkt hoppas över. Den sammanlagda omkretsen är högst 10 km. Allt som hoppas över visas som anmärkning i förslagskortet. Finns ingen annan väg kan Valhalla svara utan rutt.
- **Föredra** är inte heller tvingande. Markeringens början och slut läggs in som `through`-punkter, högst tre markeringar per delsträcka, och bara när omvägen via markeringen är högst 1,3 gånger fågelvägen plus 200 m. Reglaget **Hellre stigar** i ritläget ger dessutom gång `walkway_factor` 0,8, `use_tracks` 1,0 och `sidewalk_factor` 0,9, och cykel `use_roads` 0,2.
- **Egna stigar finns inte i Valhallas vägnät.** De fogas in vid sidan av och används bara när restiden blir kortare. Att bygga in dem i grafen kräver att paketet byggs om från OSM-data i verkstaden, där osmChange-filen kan läggas på med osmium. Det är inte gjort.
- **Ritade, hopfogade och GPX-rutter är låsta.** Vid avvikelse räknas ingen ny rutt (Ferrostar `DoNothing`), eftersom en ny rutt skulle överge den ritade linjen. Avvikelsen syns fortfarande.
- Kartmatchningen tar högst 1500 punkter. Längre linjer förenklas först. Uppehåll mellan matchningar fylls med raka bitar och märks som egen linje.

## 3. Kommandon

```
./gradlew --console=plain test verifyModuleGraph :app:assembleDebug :app:lintDebug
tools/verkstad/ritning-prov: se README (Valhalla 3.9.3 och Ferrostar 0.59.0)
```

## 4. Utfall

Bevisen ligger i [`ruttritning-testutdata/`](ruttritning-testutdata/).

| Kriterium | Bevis | Miljö | Status |
|---|---|---|---|
| Bygget, enhetstesterna (325 st, 0 fel), modulgrafen och lint | `gradle-bygg.txt` | Linux, JVM | REVISE (godkänt på JVM, ej på enheten) |
| Valhalla tar emot appens frågor (punkter, undvik, föredra, cykel, kartmatchning) | `ValhallaSvarTest`, svaren i `truth/core/src/test/resources/ritning/valhalla/` | pyvalhalla 3.9.3 med Orsa-paketet | REVISE. Undvik gav en annan väg (1805 m mot 1765 m). Kartmatchningen gav en matchning. |
| Ferrostar 0.59.0 läser och navigerar alla fem rutterna till målet utan avvikelser | `ferrostar-0.59.0-navigering.txt` | crates.io-Ferrostar, simulerad position | REVISE (samma kärna som appen, inte samma bygge) |
| valhalla-mobile 0.6.6 (Valhalla 3.9.2) på enheten | – | – | NOT_VERIFIED |
| Fingerritning, tryck, kartlager, favoritlistan, filväljare (GPX och OSM) | – | – | NOT_VERIFIED |
| Talbeskeden på enheten | – | – | NOT_VERIFIED |

Nästa steg: installera APK:n på plattan, rita en kort slinga i Orsa med **Fäst mot väg** på och av, spara den som favorit, starta om appen och öppna den igen, och exportera och importera en GPX.
