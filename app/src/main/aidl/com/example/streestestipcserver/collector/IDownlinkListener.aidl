// IDownlinkListener.aidl
package com.example.streestestipcserver.collector;
// Declare any non-default types here with import statements
interface IDownlinkListener {
    // Result for a specific write requestId
    oneway void onWriteResult(long requestId, boolean success, String message);

    // Optional status events (attach/detach/open/error codes)
    oneway void onSerialStatus(int code, String detail);
}
