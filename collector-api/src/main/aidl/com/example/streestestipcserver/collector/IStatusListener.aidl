// IStatusListener.aidl

package com.example.streestestipcserver.collector;

import com.example.streestestipcserver.collector.StatusData;

interface IStatusListener {
    oneway void onStatus(in StatusData data);
}
