extension {
    name = "extensions/jwlibrary-androidauto.mpe"
}

android {
    namespace = "app.jwlibrary.extension.androidauto"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
