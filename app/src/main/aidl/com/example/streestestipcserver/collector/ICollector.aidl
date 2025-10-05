// ICollector.aidl
package com.example.streestestipcserver.collector;
import com.example.streestestipcserver.collector.IFrameListener;
import com.example.streestestipcserver.collector.IDownlinkListener;
import com.example.streestestipcserver.collector.Aggregate;
import com.example.streestestipcserver.collector.WriteOptions;
// Declare any non-default types here with import statements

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

}