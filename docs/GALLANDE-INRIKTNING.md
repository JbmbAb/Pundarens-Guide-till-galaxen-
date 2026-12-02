> **TILLÄGG 2026-12-02:** Den styrande produktinriktningen i det här dokumentet är oförändrad. Det faktiska tekniska läget i avsnitt 9 (`prototyp/offline-kedja/`, grenen `etapp2/offline-karta`, version `0.1-etapp2`) är historiskt (etapp 2). Aktuell kod ligger i rotprojektet på `main`, version `0.10-mapillary` (versionCode 11), efter PR #10–#12. Rotappen använder Jetpack Compose sedan etapp 4. Verklig GPS och svensk TTS finns i koden sedan etapp 4; prov på målenheten för `0.10-mapillary` är NOT_VERIFIED. Se [README](../README.md) och [VERSIONER](VERSIONER.md).
>
> **TILLÄGG 2026-11-22:** [Samlad projektkontext](SAMLAD-PROJEKTKONTEXT.md) samlar tilläggen från den 21–22 november 2026.

# GÄLLANDE INRIKTNING – Pundarens Guide till Galaxen

**Version:** 1.0  
**Beslutsdatum:** 2026-11-21  
**Status:** STYRANDE  
**Företräde:** Detta dokument går före äldre PRD:er,
Stitch-briefer, README-texter och tidigare förslag
när dessa motsäger inriktningen här.

## 1. Produktens själ

Pundarens Guide till Galaxen är inte en navigator med skämt.
Det är en galaktisk, absurd och märkligt användbar
följeslagare som bland annat kan navigera.

Appen ska göra användaren glad.

Humorn ska vara en källa till distans, igenkänning och skratt
åt motsägelser, omöjliga resonemang och tillvarons
administrativa galenskap.

Det är ingen konfliktapp, diagnosapp eller sorgedagbok.
Användaren ska vilja öppna den för nöjes skull.

**Produktlöfte:**
En liten galaktisk komedimaskin som råkar kunna
hjälpa en att hitta hem.

## 2. Den överordnade principen

**Illogical Engine är produktens hjärta.**

Alla upplevelser delar samma berättarvärld:

- Don't Panic
- Cosmic Navigator
- Babel-Stoner
- Citatarkivet
- Probability Drive
- Handdukssensorn
- Vibe Protect
- Rikard-faktorn

Ingen skärm ska kännas som en separat standardapp
med påklistrade skämt.

## 3. Ton och berättarröst

Guiden uppträder som en fullständigt självsäker
galaktisk myndighet med tvivelaktig verklighetsuppfattning.

Formel:

Observation -> Paradox -> Praktisk verklighet
-> Eventuell kosmisk urspårning

Ton:

- Intelligent absurdism.
- Torr, byråkratisk ironi.
- Filosofisk dumhet med exakt formulering.
- Värme och lekfullhet.
- Personliga paradoxer framför generiska AI-vitsar.
- Glädje framför bitterhet.
- Självdistans framför personangrepp.

Det roliga är resonemangets logik,
inte att förnedra en verklig person.

## 4. Den satiriska mytologin

Se [Satirisk kanon](SATIRISK-KANON.md).

### Rikard-faktorn

"allt ont kommer från Rikard" är ett återgivet
familjeuttryck från projektets personliga bakgrund.

Enligt upphovspersonens berättelse användes uttrycket
redan i ungdomen och kommer ursprungligen från
familjetraditionen.

Den avgörande absurditeten:

Rikard kan få skulden även när han inte är närvarande
och oavsett hur länge sedan han senast var inblandad.

I appen är Rikard en mytologiserad syndabock,
inte ett påstående om verklig skuld.

Rikard får bära ansvaret för:

- Osannolika systemfel.
- Galaktisk byråkrati.
- GPS-störningar som humoristisk kommentar.
- Paradoxer och självmotsägelser.
- Missförstånd i den kosmiska administrationen.

Faktiska tekniska fel måste ändå redovisas korrekt.

### Den heliga självbildens orden

En fiktiv satirisk institution som dyrkar en
ofelbar självbild och omdefinierar kritik till angrepp.

Temat hämtar inspiration från användarens berättelser
om motsägelser och ansvarsförskjutning.

Inga verkliga personer behöver namnges i appen.

### Offerfördelningsverket

En fiktiv myndighet där ett ärende om ansvar
kan omvandlas till ett ärende om hur jobbigt det
var att behöva höra frågan.

### Engångslöftesinspektionen

En myndighet som granskar löften som upprepas
utan att motsvarande beteendeförändring kan påvisas.

### Upprepningsinstitutet

En forskningsanstalt som provar samma metod
tre gånger och förklarar att alla alternativ
därmed är uttömda.

## 5. Originalcitat och proveniens

Personliga citat är centrala för appens identitet.

Följande nivåer får inte blandas ihop:

**ORIGINAL**
Ordagrant belagt citat från ett kontrollerat källmaterial.

**ÅTERGIVET**
En formulering som återberättats eller citerats
i projektkonversationen men inte jämförts mot råkälla.

**BEARBETAD**
En uttryckligen bearbetad formulering.

**VARIATION**
Nyskriven text med spårbar koppling till ett citat.

**GENERERAD**
Helt nyskriven satir.

Ingen genererad text får anges som ett verkligt citat.

Det befintliga `data/quotes/quotes.json` är fortfarande
citatarkivets etablerade datamodell.

Nya, ännu inte källkontrollerade citat läggs först
i ett separat utkast och får inte automatiskt
uppgraderas till proveniens `original`.

Det är tillåtet att använda verkliga repliker.
Att en person nämnts i arbetskontexten innebär
inte att personens namn ska användas i appen.

## 6. Don't Panic – den centrala upplevelsen

Startsidan ska vara en upplevelse, inte en testpanel.

Den ska innehålla:

- Den stora pulserande DON'T PANIC-knappen.
- Cosmic Wisdom / Wisdom Transmission.
- Originalcitat med tydlig märkning.
- Galaktiska nyhetsmeddelanden.
- Rikard-störningar.
- Väg till Cosmic Navigator.
- Väg till Babel-Stoner.
- Status för Handdukssensorn.
- Lekfull Probability Drive.

Varje tryckning ska kännas belönande.

## 7. Babel-Stoner

Babel-Stoner ska kunna:

1. Generera absurda svar i fem etablerade lägen:
   Ansvarsförskjutaren, Den eviga cirkeln,
   Verklighetsrevisorn, Den sårade hjälten
   och Kosmisk totalförvirring.
2. Visa en galaktisk analys av vad som hände
   med den ursprungliga frågan.
3. Uppmärksamma möjliga motsägelser,
   cirkelresonemang, ämnesbyten och omvänd skuld.
4. Ha kvar intergalaktisk slang som sekundärt läge.
5. Använda citat, teman och paradoxer från arkivet.

Analysen gäller textens resonemang, inte
någon verklig persons diagnos eller inre motiv.

Analysvärden som "0 % besvarad fråga" ska vara
tydligt satiriska eller baserade på definierade regler,
aldrig förklädda kliniska mätningar.

## 8. Cosmic Navigator

Tre presentationslägen:

**Practical**
Ren och tydlig karta med platser och rutter.

**Poetic**
Atmosfäriska, poetiska och absurda överlägg.

**Improbability**
Mer energi, märkliga etiketter och kosmiska effekter.

Alla lägen använder samma korrekta geografiska fakta.

Toaletter, rastplatser, nattmat, kiosker och
andra praktiska platser är centrala.

### Absolut säkerhetsgräns

Rutt, position, sväng, avstånd och varningar
kommer från det deterministiska sanningslagret.

Illogical Engine får inte ändra dessa uppgifter.

Den får inte heller:

- Försena en körinstruktion.
- Ersätta en instruktion med omvänd psykologi.
- Säga något som kan uppfattas som fel körmanöver.
- Dölja säkerhetsrelevant information.
- Lägga glitchar ovanpå viktiga instruktioner.
- Tala över en kritisk navigeringsanvisning.

Äldre önskemål om att aldrig ge direkta order,
eller att göra stress-mikropauser före uppdatering,
är uttryckligen ersatta när de rör navigation.

Sanningslagret talar först.
Guiden kommenterar när det är säkert.

## 9. Teknik – nu gällande beslut

### Befintlig Android-prototyp

Projektet har redan Android-kod under
`prototyp/offline-kedja/`.

Bekräftad utvecklingsgren:
`etapp2/offline-karta`

Bekräftad prototypversion:
`0.1-etapp2`

Bekräftad testenhet:
Samsung SM-X900, Android 16.

Befintlig teknisk grund:

- Kotlin.
- MapLibre Android SDK för kartvisning.
- Valhalla Mobile för lokal ruttberäkning.
- Ferrostar Core för navigeringstillstånd.
- Offlinekartpaket och lokala ruttningsdata.
- Separat sanningslager.
- Kontroll mot förbjudna Google-tjänstberoenden.

**Google Maps SDK är inte gällande teknikval.**

Ingen funktion får göras beroende av
Google Maps, Google Play Services eller molnruttning.

Jetpack Compose + Material 3 är en planerad väg
för det nya produktgränssnittet,
inte ett påstående om att nuvarande prototyp
redan använder Compose.

Verklig GPS och svensk TTS ska integreras
och testas utan att kompromissa med navigationen.

### Bevara det som fungerar

Offlinekartorna på användarens installerade
enhet får inte riskeras genom ogenomtänkta
ominstallationer eller rensningar.

Utveckla produktgränssnittet ovanpå eller bredvid
den fungerande offlinekedjan.

Ändra inte kart- eller ruttningsmotor
enbart för att förbättra designen.

## 10. Visuell identitet

Källa: Stitch-skärmarna och The Sentient Archive.

- Mörkt kosmiskt djup: #0b0e14.
- Lila accent: #c799ff.
- Turkos accent: #4af8e3.
- Varm accent: #ff9dac.
- Manrope för funktionell text.
- Space Grotesk för rubriker och galaktisk visdom.
- Organiska former och asymmetri.
- Flytande HUD-element och subtila glitchar.
- Tonala ytor i stället för hårda rutnät.
- Stor, tydlig DON'T PANIC-knapp.

Handdukssensorn är den primära
visuella riktningen, kompletterad med Cosmic HUD.

Tillgänglighet och läsbarhet går före effekter.
Minskad rörelse ska respekteras.

## 11. Prioriterad utvecklingsordning

1. Bygg en ny välkomnande startsida för Guiden.
2. Integrera citatarkivet och satirisk kanon.
3. Gör Don't Panic verkligt interaktiv.
4. Återför Babel-Stoners fem samtalslägen.
5. Lägg Cosmic Navigator i en tydlig kartflik.
6. Anslut händelser från navigatorn till Illogical Engine.
7. Lägg till svensk berättarröst.
8. Integrera Probability Drive, Handdukssensorn
   och Vibe Protect.
9. Verifiera säkerhet, användbarhet och offlinefunktion.
10. Utveckla vidare mot en stabil version 1.0.

## 12. Acceptanskriterier

En ändring får inte betraktas som färdig enbart
för att den kompilerar.

Den ska uppfylla följande:

- Appen känns igen som Pundarens Guide.
- Den gör användaren glad eller nyfiken.
- Humorn är specifik, absurd och situationsanpassad.
- Originalcitat förblir oförändrade.
- Genererat material är märkt.
- Navigationen är säker och oberoende av komedin.
- Offlinefunktioner fortsätter fungera.
- Inga privata identifierande uppgifter publiceras
  utan ett medvetet beslut.
- Ingen äldre teknisk plan återinförs av misstag.

## 13. Beslutshierarki

Vid motsägelser gäller denna ordning:

1. Säkerhetskrav och korrekta faktauppgifter.
2. Detta dokument: GALLANDE-INRIKTNING.md.
3. SATIRISK-KANON.md för humor och mytologi.
4. Aktuell verifierad implementationskod.
5. DOKUMENTATIONSREVISION.md för beslutsspårning.
6. Tidigare PRD och designunderlag.
7. Ursprungliga Stitch-briefer.

Historiska dokument får inspirera,
men inte återinföra ersatta beslut.
