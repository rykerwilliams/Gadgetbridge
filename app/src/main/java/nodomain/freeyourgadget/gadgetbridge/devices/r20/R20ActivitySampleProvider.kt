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
        val byMinute = sortedMapOf<Int, GenericActivitySample>()
        for (s in super.getAllActivitySamples(timestampFrom, timestampTo)) {
            byMinute.putIfAbsent((s.timestamp / 60) * 60, s)
        }
        fun sampleAt(t: Int) = byMinute.getOrPut(t) {
            GenericActivitySample().also { it.provider = this; it.timestamp = t }
        }

        overlaySteps(timestampFrom, timestampTo, ::sampleAt)
        overlaySleep(timestampFrom, timestampTo, ::sampleAt)
        return byMinute.values.toMutableList()
    }

    private fun overlaySteps(from: Int, to: Int, sampleAt: (Int) -> GenericActivitySample) {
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
            val minutes = if (endMin > startMin) ((endMin - startMin) / 60) else 1
            val firstMin = if (endMin > startMin) startMin + 60 else endMin
            val per = delta / minutes
            var rem = delta % minutes
            for (k in 0 until minutes) {
                val t = firstMin + k * 60
                val share = per + if (rem > 0) 1 else 0
                if (rem > 0) rem--
                if (t < from || t > to || share == 0) continue
                val s = sampleAt(t)
                s.steps = maxOf(s.steps, 0) + share
                if (s.rawKind == ActivitySample.NOT_MEASURED) s.rawKind = ActivityKind.ACTIVITY.code
            }
        }
    }

    private fun overlaySleep(from: Int, to: Int, sampleAt: (Int) -> GenericActivitySample) {
        val stages = sleepStages.getAllSamples(from * 1000L, to * 1000L).toMutableList()
        sleepStages.getLastSampleBefore(from * 1000L)?.let { prev ->
            if (prev.timestamp + prev.duration * 1000L > from * 1000L) stages.add(0, prev)
        }
        LOG.debug("R20 sleep overlay: {} stage records in {}..{}", stages.size, from, to)
        for (st in stages) {
            val kind = ActivityKind.fromCode(st.stage)
            if (kind == ActivityKind.UNKNOWN) continue
            val start = ((st.timestamp / 1000L).toInt() / 60) * 60
            val end = start + maxOf(st.duration, 60)
            var t = maxOf(start, (from / 60) * 60)
            while (t < end && t <= to) {
                sampleAt(t).rawKind = kind.code
                t += 60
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
