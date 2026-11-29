plugins {
    id("com.android.application")
    id("com.google.gms.google-services")
}

val releaseStoreFile = System.getenv("SVOI_RELEASE_STORE_FILE")
val releaseStorePassword = System.getenv("SVOI_RELEASE_STORE_PASSWORD")
val releaseKeyAlias = System.getenv("SVOI_RELEASE_KEY_ALIAS")
val releaseKeyPassword = System.getenv("SVOI_RELEASE_KEY_PASSWORD")
val releaseSigningConfigured = listOf(
    releaseStoreFile,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword
).all { !it.isNullOrBlank() }

android {
    namespace = "ru.svoitaxi.client"
    compileSdk = 36

    defaultConfig {
        applicationId = "ru.svoitaxi.client"
        minSdk = 26
        targetSdk = 36
        versionCode = 5
        versionName = "1.1.2"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (releaseSigningConfigured) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword!!
                keyAlias = releaseKeyAlias!!
                keyPassword = releaseKeyPassword!!
            }
        }
    }

    buildTypes {
        debug {
            // Public test package must coexist with the installed official client.
            applicationIdSuffix = ".preview"
            versionNameSuffix = "-preview"
        }
        release {
            isMinifyEnabled = false
            if (releaseSigningConfigured) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

tasks.matching { it.name == "packageRelease" }.configureEach {
    doFirst {
        if (!releaseSigningConfigured) {
            throw GradleException(
                "Release signing is not configured. Set SVOI_RELEASE_STORE_FILE, " +
                    "SVOI_RELEASE_STORE_PASSWORD, SVOI_RELEASE_KEY_ALIAS and " +
                    "SVOI_RELEASE_KEY_PASSWORD."
            )
        }
    }
}

dependencies {
    implementation(platform("com.google.firebase:firebase-bom:34.18.0"))
    implementation("com.google.firebase:firebase-messaging")
    testImplementation("junit:junit:4.13.2")
}
