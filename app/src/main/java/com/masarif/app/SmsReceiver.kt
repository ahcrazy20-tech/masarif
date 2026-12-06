package com.masarif.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** New SMS arrived: run the pipeline in the background (it only looks at unseen messages). */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Sync.enqueue(context, delaySec = 8)
    }
}
