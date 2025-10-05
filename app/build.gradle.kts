plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    id("kotlin-parcelize")
    id("com.google.devtools.ksp") version "2.2.20-RC-2.0.2" // or align with your Kotlin/AGP

}

android {
    namespace = "com.example.streestestipcserver"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.example.streestestipcserver"
        minSdk = 30
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures {
        aidl = true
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
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions {
        jvmTarget = "11"
    }
}

dependencies {

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)

    implementation(libs.okhttp)
    implementation (libs.android.serialport.api )
    implementation (libs.androidx.room.runtime)
    implementation (libs.androidx.room.ktx)
    ksp (libs.androidx.room.compiler)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.gson)


    // Testing framework
    testImplementation (libs.kotlinx.coroutines.test)
    testImplementation (libs.mockito.core)
    // MQTT support
    //noinspection UseTomlInstead
    implementation (libs.org.eclipse.paho.android.service)
    implementation ("org.eclipse.paho:org.eclipse.paho.client.mqttv3:1.2.5")




}