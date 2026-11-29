/*  Copyright (C) 2026 The Gadgetbridge Project
    This file is part of Gadgetbridge.
    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version. */
package nodomain.freeyourgadget.gadgetbridge.devices.r20

import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.devices.GenericSleepStageSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.generic_hr.GenericHeartRateActivitySampleProvider
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession
import nodomain.freeyourgadget.gadgetbridge.entities.GenericActivitySample
import nodomain.freeyourgadget.gadgetbridge.entities.GenericMetricSampleDao
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import org.slf4j.LoggerFactory
import java.util.Calendar

/**
 * Activity samples for R20/R21 (Yucheng YCBT) rings.
 *
 * - Heart rate: from the generic HR samples (base class).
 * - Steps: the ring only reports its cumulative step count for the day (in the
 *   composite history roughly every 2-3 h, and live on each connect). Those are
 *   stored as GenericMetricSample with [STEPS_CUMULATIVE_METRIC_ID]; the increase
 *   between two readings is spread evenly over the minutes in between.
 * - Sleep: stages saved by R20DeviceSupport as GenericSleepStageSample
 *   (timestamp ms, duration in SECONDS, stage = ActivityKind code).
 */
class R20ActivitySampleProvider(private val dev: GBDevice, private val sess: DaoSession) :
    GenericHeartRateActivitySampleProvider(dev, sess) {

    private val sleepStages = GenericSleepStageSampleProvider(dev, sess)

    override fun getAllActivitySamples(timestampFrom: Int, timestampTo: Int): MutableList<GenericActivitySample> {
        // Keyed by timestamp (seconds). Sleep/step samples sit on whole minutes.
        val byTs = sortedMapOf<Int, GenericActivitySample>()
        val hrMinutes = HashMap<Int, GenericActivitySample>()
        for (s in super.getAllActivitySamples(timestampFrom, timestampTo)) {
            val m = (s.timestamp / 60) * 60
            if (hrMinutes.putIfAbsent(m, s) == null) byTs[s.timestamp] = s
        }
        fun minuteSample(t: Int): GenericActivitySample = hrMinutes[t] ?: byTs.getOrPut(t) {
            GenericActivitySample().also { it.provider = this; it.timestamp = t }
        }

        val sleep = sleepKindsByMinute(timestampFrom, timestampTo)
        overlaySteps(timestampFrom, timestampTo, sleep, ::minuteSample)
        for ((t, kind) in sleep) minuteSample(t).rawKind = kind.code

        // SleepAnalysis credits each sample with the time since the previous one.
        // HR data can be hours apart, so without a marker the first sleep minute
        // would absorb the whole gap before it (e.g. 6h20 of sleep shown as 12h).
        // Put a non-sleep marker 1 s before each run of sleep minutes and 1 minute
        // after it, so gaps outside the ring's sleep sessions don't count as sleep.
        for (t in sleep.keys) {
            if (!sleep.containsKey(t - 60) && t - 1 >= timestampFrom) addMarker(byTs, t - 1)
            if (!sleep.containsKey(t + 60) && t + 60 <= timestampTo) addMarker(byTs, t + 60)
        }
        return byTs.values.toMutableList()
    }

    private fun addMarker(byTs: java.util.SortedMap<Int, GenericActivitySample>, t: Int) {
        val existing = byTs[t]
        if (existing != null) return
        byTs[t] = GenericActivitySample().also { it.provider = this; it.timestamp = t }
    }

    /** Whole-minute timestamps -> sleep ActivityKind, from the stored sleep stages. */
    private fun sleepKindsByMinute(from: Int, to: Int): Map<Int, ActivityKind> {
        val out = HashMap<Int, ActivityKind>()
        val stages = sleepStages.getAllSamples(from * 1000L, to * 1000L).toMutableList()
        sleepStages.getLastSampleBefore(from * 1000L)?.let { prev ->
            if (prev.timestamp + prev.duration * 1000L > from * 1000L) stages.add(0, prev)
        }
        LOG.info("R20 sleep overlay: {} stage records in {}..{} (first {}, last {})",
            stages.size, from, to, stages.firstOrNull()?.timestamp, stages.lastOrNull()?.timestamp)
        for (st in stages) {
            val kind = ActivityKind.fromCode(st.stage)
            if (kind == ActivityKind.UNKNOWN) continue
            val startSec = (st.timestamp / 1000L).toInt()
            val endSec = startSec + st.duration
            // minutes whose start lies inside the stage
            var t = ((startSec + 59) / 60) * 60
            while (t < endSec && t <= to) {
                if (t >= from) out[t] = kind
                t += 60
            }
        }
        return out
    }

    private fun overlaySteps(from: Int, to: Int, sleep: Map<Int, ActivityKind>,
                             sampleAt: (Int) -> GenericActivitySample) {
        val dbDevice = DBHelper.findDevice(dev, sess) ?: return
        val points = sess.genericMetricSampleDao.queryBuilder()
            .where(
                GenericMetricSampleDao.Properties.DeviceId.eq(dbDevice.id),
                GenericMetricSampleDao.Properties.MetricType.eq(STEPS_CUMULATIVE_METRIC_ID),
                GenericMetricSampleDao.Properties.Timestamp.between((from - 2 * 86400) * 1000L, (to + 86400) * 1000L)
            )
            .orderAsc(GenericMetricSampleDao.Properties.Timestamp)
            .list()
        var prevTs = -1L
        var prevVal = 0
        var prevDay = -1L
        for (p in points) {
            val ts = p.timestamp
            val v = p.metricScore.toInt()
            val day = dayStart(ts)
            val delta: Int
            val startMs: Long
            if (prevTs >= 0 && day == prevDay) {
                delta = v - prevVal
                startMs = prevTs
            } else {
                delta = v // counter restarted at local midnight
                startMs = maxOf(day, if (prevTs >= 0) prevTs else day)
            }
            prevTs = ts; prevVal = v; prevDay = day
            if (delta <= 0) continue

            val startMin = ((startMs / 1000L).toInt() / 60) * 60
            val endMin = ((ts / 1000L).toInt() / 60) * 60
            val all = if (endMin > startMin) (startMin + 60..endMin step 60).toList() else listOf(endMin)
            // Steps happen while awake: skip minutes the ring recorded as sleep.
            val awake = all.filter { !sleep.containsKey(it) }.ifEmpty { all }
            val per = delta / awake.size
            var rem = delta % awake.size
            for (t in awake) {
                val share = per + if (rem > 0) 1 else 0
                if (rem > 0) rem--
                if (t < from || t > to || share == 0) continue
                val s = sampleAt(t)
                s.steps = maxOf(s.steps, 0) + share
                if (s.rawKind == ActivitySample.NOT_MEASURED) s.rawKind = ActivityKind.ACTIVITY.code
            }
        }
    }

    private fun dayStart(ms: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = ms
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    companion object {
        /** Private GenericMetricSample type for the ring's cumulative daily step count. */
        const val STEPS_CUMULATIVE_METRIC_ID = 1001
        private val LOG = LoggerFactory.getLogger(R20ActivitySampleProvider::class.java)
    }
}
