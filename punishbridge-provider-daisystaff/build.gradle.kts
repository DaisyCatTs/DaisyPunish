plugins {
    id("punishbridge.kotlin-library")
    id("punishbridge.published")
}

dependencies {
    implementation(project(":punishbridge-paper"))
    compileOnly(libs.paper.api)

    // compileOnly, and never shaded.
    //
    // The adapter resolves DaisyStaffApi through Bukkit's ServicesManager, so the Class object it
    // looks up has to be the same one DaisyStaff registered. Shading would give the consumer its
    // own copy under a different name and the lookup would silently return null.
    compileOnly(libs.daisystaff.api)

    testImplementation(libs.daisystaff.api)
}

publishing.publications.named<MavenPublication>("maven") {
    pom.licenses {
        license {
            name.set("Apache License, Version 2.0")
            url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
        }
    }
}
