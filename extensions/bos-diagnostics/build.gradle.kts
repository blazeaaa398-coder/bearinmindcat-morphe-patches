extension {
    name = "extensions/bos-diagnostics.mpe"
}

android {
    namespace = "org.ungoogled.bosdiag"

    defaultConfig {
        // Diagnostics must merge into every ColorOS clone under test; keep the floor
        // below the oldest clone's minSdk. Only long-stable APIs are used.
        minSdk = 26
    }
}

// Plain Java, like the other extensions: keep the Kotlin stdlib out of the dex.
configurations.configureEach {
    exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib")
    exclude(group = "org.jetbrains", module = "annotations")
}
