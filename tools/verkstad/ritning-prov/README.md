# Ruttritning: verkstadsprov (etapp 5)

Prövar appens ritade, kartmatchade och hopfogade rutter mot riktiga program, utan enheten.

1. `01-fingerdrag.py [ut.txt]` – en riktig gångväg i Orsa ur offlinepaketets Valhalla, gjord till ett
   fingerdrag med upp till 8 m darr. Resultatet ligger incheckat som
   `truth/core/src/test/resources/ritning/orsa-finger.txt`.
2. `./gradlew :truth:core:test` – `ValhallaSvarTest` bygger appens frågor med `Fragor` och skriver dem
   till `truth/core/build/ritning-osrm/fragor/`.
3. `02-valhalla-svar.py <frågor> truth/core/src/test/resources/ritning/valhalla` – kör frågorna mot
   offlinepaketets Valhalla (pyvalhalla 3.9.3; appen har valhalla-mobile 0.6.6 med Valhalla 3.9.2) och
   sparar svaren som testdata. Gärna utan nät: `unshare -rn venv/bin/python 02-valhalla-svar.py …`.
4. `./gradlew :truth:core:test` igen – testerna fogar ihop svaren och skriver resultatet till
   `truth/core/build/ritning-osrm/*.json`.
5. `cargo run --release -- ../../../truth/core/build/ritning-osrm/*.json` – Ferrostar 0.59.0 läser varje
   rutt med sin egen OSRM-parser och kör den med simulerad position och appens inställningar. Varje
   rutt ska nå `FRAMME (Complete)` utan avvikelser; talbeskeden skrivs ut.

Det här provar formatet och navigeringskärnan. Det provar inte skärmen, fingret, rösten eller
valhalla-mobile på målenheten (NOT_VERIFIED tills det är gjort på surfplattan).
