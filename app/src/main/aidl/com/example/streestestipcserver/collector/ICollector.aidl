// ICollector.aidl
package com.example.streestestipcserver.collector;
import com.example.streestestipcserver.collector.IFrameListener;
import com.example.streestestipcserver.collector.IDownlinkListener;
import com.example.streestestipcserver.collector.Aggregate;
import com.example.streestestipcserver.collector.WriteOptions;
import com.example.streestestipcserver.collector.IStatusListener;

// Declare any non-default types here with import statements
// todo putting your AIDL + parcelables into a shared API library keeps the service and any client apps in lock-step and makes upgrades sane.

//1. Create the library module
//
//File → New → New Module… → Android Library
//Name: collector-api
//Package: com.example.streestestipcserver.collector (must match the service package that declares the AIDL)
//
//Or add to settings.gradle.kts:
//
//include(":collector-api", ":app-service", ":app-client")
//
//
//2.
//-keep class com.example.streestestipcserver.collector.** { *; }
//3.Put AIDL and models in the module
//collector-api/
//  src/main/aidl/com/example/streestestipcserver/collector/
//    ICollector.aidl
//    IStatusListener.aidl
//    StatusData.aidl
//  src/main/java/com/example/streestestipcserver/collector/
//    StatusData.kt
//    StatusEnums.kt
//    ApiConstants.kt
//4.Use the API module from apps
//
//      Service app build.gradle.kts:
//
//      dependencies {
//        implementation(project(":collector-api"))
//        // ... service-specific deps
//      }
//
//
//      Client app build.gradle.kts:
//
//      dependencies {
//        implementation(project(":collector-api"))
//        // ... client-specific deps
//      }
//5.(Optional) Publish and consume as AAR
//
//        If the client lives in a different repo:
//
//        From API repo:
//
//        ./gradlew :collector-api:publishToMavenLocal
//
//
//        In the client/service repo build.gradle.kts:
//
//        repositories {
//          mavenLocal()
//          google()
//          mavenCentral()
//        }
//        dependencies {
//          implementation("com.example:collector-api:1.0.0")
//        }

interface ICollector {
     void start();
     void stop();
     void setServerUrl(String url);
     long getSentCount();
    // 0 = MOCK, 1 = REAL (licheedev)
    void setSourceMode(int mode);

    // For REAL driver:
    void setSerialConfig(String devicePath, int baudrate);

    // Optional: write downlink bytes to the serial port (REAL or MOCK)
    void writeToSerial(in byte[] data);
 // === Parsed frame streaming ===
    void registerListener(IFrameListener cb);
    void unregisterListener(IFrameListener cb);




    // New: with options (framing, retries, expect-ack, timeout, ack pattern)
    long writeToSerialEx(in byte[] data, in WriteOptions opts);

    // Downlink results / status channel
    void registerDownlinkListener(IDownlinkListener cb);
    void unregisterDownlinkListener(IDownlinkListener cb);

     // 24h aggregate (last 24h)
     Aggregate getLast24hAggregate();


 // NEW: parsed status stream (typed)
    void registerStatusListener(IStatusListener cb);
    void unregisterStatusListener(IStatusListener cb);
}