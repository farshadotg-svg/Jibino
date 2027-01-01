plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val ksB64 = file("../signing/jibino.p12.b64")
val ks = file("../signing/jibino.p12")
if (!ks.exists() && ksB64.exists()) {
    ks.writeBytes(java.util.Base64.getDecoder().decode(ksB64.readText().trim()))
}

android {
    namespace = "ir.farshad.jibino"
    compileSdk = 35

    defaultConfig {
        applicationId = "ir.farshad.jibino"
        minSdk = 26
        targetSdk = 35
        versionCode = 7
        versionName = "2.5.1"
    }

    signingConfigs {
        create("stable") {
            storeFile = file("../signing/jibino.p12")
            storePassword = "jibino-farshad-2027"
            keyAlias = "jibino"
            keyPassword = "jibino-farshad-2027"
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("stable")
        }
        getByName("debug") {
            signingConfig = signingConfigs.getByName("stable")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("androidx.biometric:biometric:1.1.0")
}

val deleteIconB64 by tasks.registering(Delete::class) {
    delete(fileTree("src/main/res") { include("**/*.b64") })
}
tasks.named("preBuild") { dependsOn(deleteIconB64) }
