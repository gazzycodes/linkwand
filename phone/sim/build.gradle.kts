// The phone's end of the link as a program for a computer: the same code the app runs, without Android around it.
plugins {
    kotlin("jvm") version "2.1.0"
    application
}

dependencies {
    implementation("org.json:json:20240303")
    implementation("com.google.zxing:core:3.5.3")
}

kotlin { compilerOptions { suppressWarnings.set(true) } }

sourceSets {
    main {
        kotlin.setSrcDirs(
            listOf(
                "src",
                "../app/src/main/kotlin/com/urujlabs/linkwand/link",
                "../app/src/main/kotlin/com/urujlabs/linkwand/core",
            )
        )
    }
}

application { mainClass.set("com.urujlabs.linkwand.sim.MainKt") }
