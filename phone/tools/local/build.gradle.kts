// Checks the app without an Android SDK: compiles the sources against Robolectric's Android jar and
// runs the tests with real drawing. GitHub builds the real app; this never makes an APK.
plugins { kotlin("jvm") version "2.1.0" }

val robo = File(System.getenv("ROBO_DIR") ?: (System.getProperty("user.home") + "/.robo"))
val droid = robo.resolve("android-all-15-robolectric-12650502.jar")

dependencies {
    compileOnly(files(droid))
    testImplementation(files(droid))
    implementation("com.google.zxing:core:3.5.3")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1") {
        exclude(group = "androidx.test")
        exclude(group = "androidx.test.espresso")
        exclude(group = "androidx.test.ext")
        exclude(group = "androidx.annotation")
    }
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        suppressWarnings.set(true)
        freeCompilerArgs.add("-Xnullability-annotations=@android.annotation:ignore")
    }
}

sourceSets {
    // "gen" holds a stand-in for the R class the Android build makes.
    main {
        java.setSrcDirs(listOf("gen"))
        kotlin.setSrcDirs(listOf("../../app/src/main/kotlin", "gen"))
        resources.setSrcDirs(emptyList<String>())
    }
    test {
        java.setSrcDirs(listOf("stubs"))
        kotlin.setSrcDirs(listOf("../../app/src/test/kotlin", "../../app/src/androidTest/kotlin"))
        resources.setSrcDirs(listOf("../../app/src/main/assets"))
    }
}

tasks.register("resolveAll") {
    doLast {
        listOf(
                "testRuntimeClasspath",
                "testCompileClasspath",
                "kotlinCompilerClasspath",
                "kotlinBuildToolsApiClasspath",
                "kotlinCompilerPluginClasspathMain",
            )
            .forEach { n -> configurations.findByName(n)?.resolve() }
    }
}

tasks.test {
    systemProperty("robolectric.offline", "true")
    systemProperty("robolectric.usePreinstrumentedJars", "false")
    systemProperty("robolectric.dependency.dir", robo.path)
    systemProperty("shots", rootDir.resolve("build/shots").path)
    systemProperty("pc", System.getProperty("pc") ?: "47180")
    maxHeapSize = "3g"
    jvmArgs("--add-opens=java.base/java.io=ALL-UNNAMED", "-Dsun.jnu.encoding=UTF-8")
    environment("LC_ALL", "C.UTF-8") // for files handed over by other apps
    testLogging {
        showStandardStreams = true
        events("failed", "passed")
    }
    outputs.upToDateWhen { false }
}
