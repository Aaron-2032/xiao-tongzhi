buildscript {
    // AGP 9 內建 Kotlin；指定版本要跟 compose 外掛一致
    dependencies { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0") }
}
plugins {
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
    id("com.google.gms.google-services") version "4.6.0" apply false
}
