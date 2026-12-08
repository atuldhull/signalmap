package org.signalmap.data

import android.util.Log
import org.signalmap.core.*

/** PHASE-0 STUB so the app compiles. Owner B replaces this with the Room-backed SampleSink. */
class LogSink : SampleSink {
    override fun wifi(s: WifiSample) { Log.d(TAG, s.toString()) }
    override fun cell(s: CellSample) { Log.d(TAG, s.toString()) }
    override fun service(s: ServiceSample) { Log.d(TAG, s.toString()) }
    override fun anchor(a: Anchor) { Log.d(TAG, a.toString()) }
    override fun position(p: PositionFix) { Log.d(TAG, p.toString()) }
    private companion object { const val TAG = "SampleSink" }
}
