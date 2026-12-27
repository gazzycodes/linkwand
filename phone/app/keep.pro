# Names stay readable in a crash report. Nothing here is secret.
-dontobfuscate
-dontwarn javax.annotation.**
# The test on real Androids runs inside this very build and needs all of Kotlin. It costs a few hundred kilobytes and keeps what is tested and what is installed the same.
-keep class kotlin.** { *; }
-dontwarn kotlin.**
