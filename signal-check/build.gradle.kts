plugins {
    alias(libs.plugins.android.application)
}

android {
    sourceSets.getByName("main").java.srcDir(rootProject.file("shared/signalcheck-simulation"))
    namespace = "com.clony.signalcheck"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.clony.signalcheck"
        minSdk = 24
        targetSdk = 35
        versionCode = 12
        versionName = "1.11"
    }
}
