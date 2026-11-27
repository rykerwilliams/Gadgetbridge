/*  Copyright (C) 2026 The Gadgetbridge Project
    This file is part of Gadgetbridge.
    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version. */
package nodomain.freeyourgadget.gadgetbridge.devices.r20

import nodomain.freeyourgadget.gadgetbridge.devices.GenericSleepStageSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.generic_hr.GenericHeartRateActivitySampleProvider
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession
import nodomain.freeyourgadget.gadgetbridge.entities.GenericActivitySample
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import org.slf4j.LoggerFactory

/**
 * Activity samples for R20/R21 (Yucheng YCBT) rings.
 *
 * The base provider only turns heart-rate records into activity samples, so the sleep
 * stages that R20DeviceSupport saves as GenericSleepStageSample never reached the sleep
 * charts. This overlays those stages onto per-minute samples.
 *
 * R20DeviceSupport stores each stage with: timestamp in ms, duration in SECONDS,
 * and stage = an ActivityKind code (DEEP/LIGHT/REM/AWAKE_SLEEP).
 */
class R20ActivitySampleProvider(device: GBDevice, session: DaoSession) :
    GenericHeartRateActivitySampleProvider(device, session) {

    private val sleepStages = GenericSleepStageSampleProvider(device, session)

    override fun getAllActivitySamples(timestampFrom: Int, timestampTo: Int): MutableList<GenericActivitySample> {
        val byMinute = sortedMapOf<Int, GenericActivitySample>()
        for (s in super.getAllActivitySamples(timestampFrom, timestampTo)) {
            byMinute.putIfAbsent((s.timestamp / 60) * 60, s)
        }

        val stages = sleepStages.getAllSamples(timestampFrom * 1000L, timestampTo * 1000L).toMutableList()
        sleepStages.getLastSampleBefore(timestampFrom * 1000L)?.let { prev ->
            if (prev.timestamp + prev.duration * 1000L > timestampFrom * 1000L) stages.add(0, prev)
        }
        LOG.debug("R20 sleep overlay: {} stage records in {}..{}", stages.size, timestampFrom, timestampTo)

        for (st in stages) {
            val kind = ActivityKind.fromCode(st.stage)
            if (kind == ActivityKind.UNKNOWN) continue
            val start = ((st.timestamp / 1000L).toInt() / 60) * 60
            val end = start + maxOf(st.duration, 60)
            var t = maxOf(start, (timestampFrom / 60) * 60)
            while (t < end && t <= timestampTo) {
                val sample = byMinute.getOrPut(t) {
                    GenericActivitySample().also {
                        it.provider = this
                        it.timestamp = t
                    }
                }
                sample.rawKind = kind.code
                t += 60
            }
        }
        return byMinute.values.toMutableList()
    }

    companion object {
        private val LOG = LoggerFactory.getLogger(R20ActivitySampleProvider::class.java)
    }
}
