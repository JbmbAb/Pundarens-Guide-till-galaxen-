# Versionshistorik – Pundarens Guide till Galaxen

Sammanställd 2026-12-02 (Europe/Stockholm) från `app/build.gradle.kts`, `app/.../AppGraph.kt` (`BuildInfo.VERSION`) och git-historiken på `main`. Inget är gissat. En version räknas inte som provad på målenheten bara för att den är sammanslagen.

Aktuell version på `main`: **0.10-mapillary** (versionCode 11).

## Rotappen (`se.pundaren.guide`)

| Version | versionCode | Commit (Europe/Stockholm) | Vad som tillkom | PR mot main |
|---|---|---|---|---|
| 0.4-etapp4 | 4 | `c74d1c6`, 2026-11-21 11.54 | Appen i rotprojektet, röst med två kanaler, sanningskärnans enhetsadaptrar | #8 |
| 0.5-etapp5 | 4 | `61ec14d`, 2026-11-21 13.30 | Skämt som bär last inkopplade i appen | #8 |
| 0.6-etapp6 | 5 | `34afc96`, 2026-11-21 18.41 | Convoy-rutan med QR-kod, skanning och kartprick | #8 |
| 0.7-galaxen | 6 | `37ca6dc`, 2026-11-23 00.56 | Startsida med DON'T PANIC och fyra flikar (Hem, Karta, Babel, Reglage), Löftesregistret | #9 |
| 0.8-ruttritning | 7 | `8f143ce`, 2026-12-01 11.30 | Ruttritning, egna gångvägar, undvik/föredra, GPX och favoritlista | #11 |
| 0.9-kartlager | 8 | `e1e4c81`, 2026-12-01 12.07 | Kartlager ihopslaget med ruttritning på kartlagergrenen | – |
| 0.9.1-kartlager | 9 | `8f6620c`, 2026-12-01 12.12 | Rättelse av granskningsfynd i PR #10 | – |
| 0.9.2-kartlager | 10 | `4675f00`, 2026-12-01 12.24 | Lagerkortens tillstånd följer lager-id vid omordning | #10 |
| 0.10-mapillary | 11 | `b454d6c`, 2026-12-01 15.25 | Gatubilder från Mapillary som kartlager, via kartproxyn | #12 |

Etapp 7 (Babel-Stoner som spel, frågebokföring och encyklopedi, `f277a59` 2026-11-21 13.48, PR #8) ändrade inte `versionName`.

## Historisk prototyp (`se.pundaren.guide.prototyp.offlinekedja`)

Version `0.1-etapp2` (versionCode 1) under `prototyp/offline-kedja/`, grenen `etapp2/offline-karta`, PR #6. Teknikprov för offlinekedjan Valhalla Mobile → Ferrostar → MapLibre. Inte den aktuella appen.

## Bibliotek (oförändrade sedan etapp 2)

Ur `gradle/libs.versions.toml` och etapp 2-protokollet:

- MapLibre Native 13.7.1
- Valhalla Mobile 0.6.6 (Valhalla 3.9.2)
- Ferrostar Core 0.59.0

Verkstadens ruttbyggare har använt pyvalhalla 3.9.1 (etapp 2-protokollet). `tools/verkstad/ritning-prov/README.md` nämner pyvalhalla 3.9.3. Vilken av de två som just nu ligger i verkstadsmiljön är **NOT_VERIFIED** i den här översynen.

## APK-leverans

Ägarens regel: APK:er läggs i Google Drive-mappen `Pundaren_Guide_till_galaxen`. Fil över 100 MB läggs som privat GitHub-förhandsrelease. Drive-mappen har inte öppnats här. Belagda exempel i verifieringsprotokollen: etapp 2 (F-03-APK:n 137 MB som förhandsrelease `etapp2-prov-641cf5c`, eftersom Drive begränsade till 100 MB) och etapp 3 (`etapp3-tal-prov-7b10de2`).

Prov på målenheten (Samsung SM-X900) för `0.10-mapillary` är **NOT_VERIFIED**.
