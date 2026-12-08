package org.signalmap.data

import org.signalmap.core.Anchor
import org.signalmap.core.CellSample
import org.signalmap.core.PositionFix
import org.signalmap.core.SampleSink
import org.signalmap.core.ServiceSample
import org.signalmap.core.WifiSample

/**
 * The app-wide SampleSink that replaces the Phase-0 LogSink in AppGraph (wrap it: LiveTee(RecordingSink)).
 * While a survey runs, SurveyService attaches that session's SessionRecorder; between surveys samples are dropped.
 */
object RecordingSink : SampleSink {
    @Volatile private var target: SessionRecorder? = null

    fun attach(r: SessionRecorder?) { target = r }

    override fun wifi(s: WifiSample) { target?.wifi(s) }
    override fun cell(s: CellSample) { target?.cell(s) }
    override fun service(s: ServiceSample) { target?.service(s) }
    override fun anchor(a: Anchor) { target?.anchor(a) }
    override fun position(p: PositionFix) { target?.position(p) }
}
