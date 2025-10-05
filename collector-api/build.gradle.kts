import com.android.build.gradle.internal.scope.publishBuildArtifacts

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    id("kotlin-parcelize")                         // for @Parcelize parcelables used by AIDL
    kotlin("plugin.serialization") version "1.9.24" // if you also want JSON in shared model
    id("maven-publish")                            // optional: publish AAR
}

android {
    namespace = "com.example.streestestipcserver.collector"
    compileSdk = 36

    defaultConfig {
        minSdk = 30

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
        // AIDL works out of the box when files are under src/main/aidl/...
        sourceSets["main"].aidl.srcDirs("src/main/aidl")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    buildFeatures {
        aidl = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions {
        jvmTarget = "11"
    }
    // This is the AGP (Android Gradle Plugin) publishing block,
    // used to expose a specific variant as a "component" for MavenPublication.
    publishing {
        singleVariant("release") {
            withSourcesJar()
            // withJavadocJar() // uncomment if you generate javadoc jars
        }
    }

}

dependencies {

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    implementation(kotlin("stdlib"))
    implementation(libs.kotlinx.serialization.json) // optional if you JSON from here
}
