import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Signature des versions publiées : la clé reste hors du dépôt. Chemin par défaut
// ~/.config/halotv/keystore.properties (storeFile, storePassword, keyAlias,
// keyPassword), ou celui de la variable HALOTV_KEYSTORE_PROPERTIES. Sans ce
// fichier, la version release est simplement produite non signée.
val releaseKeystoreProperties = file(
    System.getenv("HALOTV_KEYSTORE_PROPERTIES")
        ?: "${System.getProperty("user.home")}/.config/halotv/keystore.properties"
).takeIf { it.isFile }?.let { propertiesFile ->
    Properties().apply { propertiesFile.inputStream().use(::load) }
}

android {
    namespace = "com.halotv.app"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.halotv.app"
        minSdk = 26
        targetSdk = 28
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        releaseKeystoreProperties?.let { properties ->
            create("release") {
                storeFile = file(properties.getProperty("storeFile"))
                storePassword = properties.getProperty("storePassword")
                keyAlias = properties.getProperty("keyAlias")
                keyPassword = properties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            signingConfigs.findByName("release")?.let { signingConfig = it }
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
    lint {
        // L'app n'est pas distribuée sur Google Play : l'exigence de targetSdk récent
        // ne s'applique pas, et targetSdk 28 est volontaire (TV Android 8).
        disable += "ExpiredTargetSdkVersion"
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.okhttp)
    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
