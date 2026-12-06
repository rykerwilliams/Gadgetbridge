/*  Copyright (C) 2026 The Gadgetbridge Project

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Percentage
import androidx.health.connect.client.units.Power
import nodomain.freeyourgadget.gadgetbridge.devices.GenericMetricSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.TimeSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.miscale.MiScaleBodyMetrics
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession
import nodomain.freeyourgadget.gadgetbridge.entities.GenericMetricSample
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneOffset
import kotlin.reflect.KClass

/** Metric samples of one private type (the Mi scale's body-composition values). */
internal class SingleMetricSampleProvider(
    device: GBDevice,
    session: DaoSession,
    private val metricType: Int
) : GenericMetricSampleProvider(device, session) {
    override fun getAllSamples(timestampFrom: Long, timestampTo: Long): List<GenericMetricSample> =
        super.getAllSamples(timestampFrom, timestampTo).filter { it.metricType == metricType }
}

internal abstract class AbstractBodyCompositionSyncer<TRecord : Record>(
    private val metricType: Int
) : AbstractTimeSampleSyncer<GenericMetricSample, TRecord>() {
    override fun getSampleProvider(gbDevice: GBDevice, daoSession: DaoSession): TimeSampleProvider<out GenericMetricSample>? {
        if (!gbDevice.deviceCoordinator.supportsWeightMeasurement(gbDevice)) return null
        return SingleMetricSampleProvider(gbDevice, daoSession, metricType)
    }
}

internal object BodyFatSyncer : AbstractBodyCompositionSyncer<BodyFatRecord>(MiScaleBodyMetrics.METRIC_FAT_PERCENT) {
    override val logger: Logger = LoggerFactory.getLogger(BodyFatSyncer::class.java)
    override val recordClass: KClass<BodyFatRecord> = BodyFatRecord::class
    override fun convertSample(sample: GenericMetricSample, offset: ZoneOffset, metadata: Metadata, deviceName: String): BodyFatRecord? {
        val v = sample.metricScore
        if (v !in 0.0..100.0) return null
        return BodyFatRecord(time = Instant.ofEpochMilli(sample.timestamp), zoneOffset = offset,
            percentage = Percentage(v), metadata = metadata)
    }
}

internal object BoneMassSyncer : AbstractBodyCompositionSyncer<BoneMassRecord>(MiScaleBodyMetrics.METRIC_BONE_KG) {
    override val logger: Logger = LoggerFactory.getLogger(BoneMassSyncer::class.java)
    override val recordClass: KClass<BoneMassRecord> = BoneMassRecord::class
    override fun convertSample(sample: GenericMetricSample, offset: ZoneOffset, metadata: Metadata, deviceName: String): BoneMassRecord? {
        val v = sample.metricScore
        if (v !in 0.0..100.0) return null
        return BoneMassRecord(time = Instant.ofEpochMilli(sample.timestamp), zoneOffset = offset,
            mass = Mass.kilograms(v), metadata = metadata)
    }
}

internal object LeanBodyMassSyncer : AbstractBodyCompositionSyncer<LeanBodyMassRecord>(MiScaleBodyMetrics.METRIC_LEAN_MASS_KG) {
    override val logger: Logger = LoggerFactory.getLogger(LeanBodyMassSyncer::class.java)
    override val recordClass: KClass<LeanBodyMassRecord> = LeanBodyMassRecord::class
    override fun convertSample(sample: GenericMetricSample, offset: ZoneOffset, metadata: Metadata, deviceName: String): LeanBodyMassRecord? {
        val v = sample.metricScore
        if (v !in 0.0..1000.0) return null
        return LeanBodyMassRecord(time = Instant.ofEpochMilli(sample.timestamp), zoneOffset = offset,
            mass = Mass.kilograms(v), metadata = metadata)
    }
}

internal object BasalMetabolicRateSyncer : AbstractBodyCompositionSyncer<BasalMetabolicRateRecord>(MiScaleBodyMetrics.METRIC_BMR_KCAL) {
    override val logger: Logger = LoggerFactory.getLogger(BasalMetabolicRateSyncer::class.java)
    override val recordClass: KClass<BasalMetabolicRateRecord> = BasalMetabolicRateRecord::class
    override fun convertSample(sample: GenericMetricSample, offset: ZoneOffset, metadata: Metadata, deviceName: String): BasalMetabolicRateRecord? {
        val v = sample.metricScore
        if (v !in 0.0..10000.0) return null
        return BasalMetabolicRateRecord(time = Instant.ofEpochMilli(sample.timestamp), zoneOffset = offset,
            basalMetabolicRate = Power.kilocaloriesPerDay(v), metadata = metadata)
    }
}

/** Health Connect wants water as a mass; derived from water % and the reading's weight. */
internal object BodyWaterMassSyncer : AbstractBodyCompositionSyncer<BodyWaterMassRecord>(MiScaleBodyMetrics.METRIC_WATER_PERCENT) {
    override val logger: Logger = LoggerFactory.getLogger(BodyWaterMassSyncer::class.java)
    override val recordClass: KClass<BodyWaterMassRecord> = BodyWaterMassRecord::class
    override fun convertSample(sample: GenericMetricSample, offset: ZoneOffset, metadata: Metadata, deviceName: String): BodyWaterMassRecord? {
        val pct = sample.metricScore
        val weightKg = WaterWeightLookup.weightAt(sample) ?: return null
        val v = weightKg * pct / 100.0
        if (v !in 0.0..1000.0) return null
        return BodyWaterMassRecord(time = Instant.ofEpochMilli(sample.timestamp), zoneOffset = offset,
            mass = Mass.kilograms(v), metadata = metadata)
    }
}

/** Looks up the weight stored for the same weigh-in (same device, same timestamp). */
internal object WaterWeightLookup {
    fun weightAt(sample: GenericMetricSample): Double? = try {
        nodomain.freeyourgadget.gadgetbridge.GBApplication.acquireDbReadOnly().use { db ->
            db.daoSession.miScaleWeightSampleDao.queryBuilder()
                .where(
                    nodomain.freeyourgadget.gadgetbridge.entities.MiScaleWeightSampleDao.Properties.DeviceId.eq(sample.deviceId),
                    nodomain.freeyourgadget.gadgetbridge.entities.MiScaleWeightSampleDao.Properties.Timestamp.eq(sample.timestamp)
                ).list().firstOrNull()?.weightKg?.toDouble()
        }
    } catch (e: Exception) {
        null
    }
}

/** All body-composition syncers, run together with weight. */
internal val bodyCompositionSyncers: List<AbstractBodyCompositionSyncer<*>> = listOf(
    BodyFatSyncer, BoneMassSyncer, LeanBodyMassSyncer, BasalMetabolicRateSyncer, BodyWaterMassSyncer
)
