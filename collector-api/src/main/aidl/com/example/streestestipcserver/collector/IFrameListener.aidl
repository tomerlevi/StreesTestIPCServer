// IFrameListener.aidl
package com.example.streestestipcserver.collector;

// Declare any non-default types here with import statements

import com.example.streestestipcserver.collector.ParsedFrame;

// oneway = non-blocking fire-and-forget
interface IFrameListener {
    oneway void onFrame(in ParsedFrame frame);
}