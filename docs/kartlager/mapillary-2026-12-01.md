# Mapillary (gatubilder) – prov och villkor, 2026-12-01

Ägarens beställning: "Mapillary". Ägaren lämnade en klientnyckel (miljövariabeln `MAPILLARY_TOKEN`).
Nyckeln finns inte i repot, appen eller loggar. Den används bara av kartproxyn (`tools/kartproxy`).

## Arkitektur (beslut)

Mapillarys klientnycklar är gjorda för att ligga i klienten, men ägarens regel är att inga nycklar ska finnas
i git, loggar eller APK. Därför går allt via kartproxyn på Mimer, precis som Lantmäteriets lager:

- Kartan hämtar täckningsrutor från `{proxy}/mly/tiles/{z}/{x}/{y}.mvt`.
- Ett tryck på kartan (lagret på, ingen tur pågår) frågar `{proxy}/mly/nara`, hämtar bilden via
  `{proxy}/mly/bild/{id}.jpg` och sekvensen via `{proxy}/mly/sekvens/{id}` för föregående/nästa.
- Appen talar bara med proxyn. Mapillary ser proxyns adress, inte telefonens.

Alternativet att skriva in nyckeln i appen (sparad lokalt) valdes bort: då hamnar nyckeln på enheten och i
varje anrop därifrån, och proxyn behövs ändå för Lantmäteriet.

## Täckning (prov med nyckeln)

Täckningsrutan z14 är ungefär 1,2 × 1,2 km kring orten. Graph API frågades om bilder inom ungefär 2 × 2 km
(högst 2 000 per fråga; 2 000 betyder att taket nåddes).

| Ort | Bilder i rutan z14 | Sekvenser (z14) | Bilder via Graph API | Fotografer (Graph) | År |
|---|---|---|---|---|---|
| Orsa | 7 141 | 48 | ≥ 2 000 | 3 | 2015–2026 |
| Mora | 6 984 | 116 | ≥ 2 000 | 13 | 2015–2026 |
| Rättvik | 5 712 | 64 | ≥ 2 000 | 11 | 2015–2026 |
| Ljusdal | 7 111 | 66 | ≥ 2 000 | 3 | 2015–2025 |
| Sveg (Härjedalen) | 833 | 36 | 1 302 | 6 | 2014–2023 |
| Funäsdalen (Härjedalen) | 798 | 30 | 1 566 | 4 | 2014–2021 |
| Älvdalen | 132 | 12 | 1 440 | 9 | 2015–2024 |

Tätorterna i F-03 har god täckning. Landsbygden däremellan är inte provad (NOT_VERIFIED). Rutan för Älvdalen
låg delvis utanför centrum, därav färre bilder i rutan än i Graph-frågan.

## Licens och villkor

- **Bilderna:** CC BY-SA 4.0 (Mapillarys användarvillkor avsnitt 3 b och hjälpsidan om licenser).
  Upphov: "titel" av "användarnamn", licensierad CC BY-SA. Appen visar fotograf, datum, licensen och
  Mapillary under varje bild, med länk till bildens sida.
- **Utvecklarvillkor (avsnitt 11):** Mapillary ska anges med logotyp och länk. Appen visar namnet och
  länken men inte logotypen: **NOT_VERIFIED** att det räcker.
- **Navigering (avsnitt 5):** Mapillary får inte användas "with any products, systems, or applications for
  or in connection with real-time navigation or route guidance, such as turn-by-turn route guidance that is
  synchronized to the position of a sensor-enabled device". Pundarens Guide har sväng-för-sväng-vägledning.
  Därför är lagret och bildvisaren avstängda under en tur (och vid simulering och framme), och visaren följer
  aldrig positionen. Om det räcker för att uppfylla villkoren när samma app också navigerar är **NOT_VERIFIED**.
  Säkrast är att fråga support@mapillary.com.
- **Offline:** villkoren tillåter inte uttryckligen lagring för offline och förbjuder kopiering och massuttag
  som Mapillary inte godkänt. Offline: **NOT_VERIFIED** (nedladdning spärrad i grinden). Vektorlager kan
  dessutom aldrig laddas ner i appen.
- **Gränser:** täckningsrutor 50 000 per dag och app, sökningar 10 000 per minut (API-dokumentationen).

Källor: https://www.mapillary.com/terms (gäller från 2024-02-15),
https://help.mapillary.com/hc/en-us/articles/115001770409-Licenses,
https://www.mapillary.com/developer/api-documentation.
