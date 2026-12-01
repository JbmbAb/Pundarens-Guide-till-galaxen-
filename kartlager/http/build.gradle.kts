// :kartlager:http – hämtar kartrutor över https med vanliga HTTP-anrop ur JDK:n, för valbar
// nedladdning av ett område. Inget nätverksbibliotek, och ingen nyckel passerar här: lager som kräver
// nyckel (Lantmäteriet) hämtas via ägarens egen kartproxy (tools/kartproxy).
dependencies {
    "api"(project(":kartlager:api"))
    "testImplementation"(libs.junit)
}
