package org.signalmap.cell

import org.signalmap.core.CellSource
import org.signalmap.core.SampleSink

/** PHASE-0 STUB so the app compiles. Owner C replaces this with the real TelephonyCallback source. */
class StubCellSource : CellSource {
    override fun start(sink: SampleSink) {}
    override fun stop() {}
    override fun subscriptions(): List<Pair<Int, String>> = emptyList()
}
