/*  Copyright (C) 2019-2024 Andreas Shimokawa, Arjan Schrijver, Damien Gaignon,
    Jean-François Greffier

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.miscale;

import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.os.Parcelable;
import android.widget.Toast;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler;
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventVersionInfo;
import nodomain.freeyourgadget.gadgetbridge.devices.MiScaleWeightSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.devices.GenericMetricSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.devices.miscale.MiScaleBodyMetrics;
import nodomain.freeyourgadget.gadgetbridge.entities.GenericMetricSample;
import nodomain.freeyourgadget.gadgetbridge.entities.MiScaleWeightSample;
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.service.btle.AbstractBTLESingleDeviceSupport;
import nodomain.freeyourgadget.gadgetbridge.service.btle.BLETypeConversions;
import nodomain.freeyourgadget.gadgetbridge.service.btle.GattCharacteristic;
import nodomain.freeyourgadget.gadgetbridge.service.btle.GattService;
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder;
import nodomain.freeyourgadget.gadgetbridge.service.btle.profiles.IntentListener;
import nodomain.freeyourgadget.gadgetbridge.service.btle.profiles.deviceinfo.DeviceInfo;
import nodomain.freeyourgadget.gadgetbridge.service.btle.profiles.deviceinfo.DeviceInfoProfile;
import nodomain.freeyourgadget.gadgetbridge.util.GB;

public class MiCompositionScaleDeviceSupport extends AbstractBTLESingleDeviceSupport {
    private static final Logger LOG = LoggerFactory.getLogger(MiCompositionScaleDeviceSupport.class);

    private final DeviceInfoProfile<MiCompositionScaleDeviceSupport> deviceInfoProfile;
    private final GBDeviceEventVersionInfo versionCmd = new GBDeviceEventVersionInfo();

    public MiCompositionScaleDeviceSupport() {
        super(LOG);
        addSupportedService(GattService.UUID_SERVICE_GENERIC_ACCESS);
        addSupportedService(GattService.UUID_SERVICE_GENERIC_ATTRIBUTE);
        addSupportedService(GattService.UUID_SERVICE_DEVICE_INFORMATION);
        addSupportedService(GattService.UUID_SERVICE_BODY_COMPOSITION);
        addSupportedService(UUID.fromString("00001530-0000-3512-2118-0009af100700"));

        deviceInfoProfile = new DeviceInfoProfile<>(this);
        final IntentListener mListener = intent -> {
            if (DeviceInfoProfile.ACTION_DEVICE_INFO.equals(intent.getAction())) {
                final Parcelable deviceInfo = intent.getParcelableExtra(DeviceInfoProfile.EXTRA_DEVICE_INFO);
                if (deviceInfo != null) {
                    handleDeviceInfo((DeviceInfo) deviceInfo);
                }
            }
        };
        deviceInfoProfile.addListener(mListener);
        addSupportedProfile(deviceInfoProfile);
    }

    @Override
    protected TransactionBuilder initializeDevice(final TransactionBuilder builder) {
        builder.setDeviceState(GBDevice.State.INITIALIZING);

        LOG.debug("Requesting Device Info!");
        deviceInfoProfile.requestDeviceInfo(builder);
        builder.setDeviceState(GBDevice.State.INITIALIZED);

        // Weight and body composition
        builder.setCallback(this);
        builder.notify(GattCharacteristic.UUID_CHARACTERISTIC_BODY_COMPOSITION_MEASUREMENT, true);

        return builder;
    }

    @Override
    public boolean onCharacteristicChanged(final BluetoothGatt gatt, final BluetoothGattCharacteristic characteristic, final byte[] data) {
        if (super.onCharacteristicChanged(gatt, characteristic, data)) {
            return true;
        }

        final UUID characteristicUUID = characteristic.getUuid();
        if (characteristicUUID.equals(GattCharacteristic.UUID_CHARACTERISTIC_BODY_COMPOSITION_MEASUREMENT)) {
            final byte flags = data[1];
            final boolean stabilized = testBit(flags, 5) && !testBit(flags, 7);

            if (stabilized) {
                final int year = BLETypeConversions.toUint16(data, 2);
                final int month = BLETypeConversions.toUnsigned(data, 4);
                final int day = BLETypeConversions.toUnsigned(data, 5);
                final int hour = BLETypeConversions.toUnsigned(data, 6);
                final int minute = BLETypeConversions.toUnsigned(data, 7);
                final int second = BLETypeConversions.toUnsigned(data, 8);
                final Calendar c = GregorianCalendar.getInstance();
                c.set(year, month - 1, day, hour, minute, second);
                final Date date = c.getTime();

                // Mi Body Composition Scale 2 puts the unit in byte 0 (bit 0 = lb) and
                // byte 1 (bit 6 = jin); readings in lb/jin are in 1/100 units, kg in 1/200.
                // (The generic WeightMeasurement decoder checks byte 1 bit 0, the Mi Scale 1
                // layout, which read a 175.2 lb reading as 87.6 kg.)
                final int rawWeight = BLETypeConversions.toUint16(data, 11);
                final boolean isLbs = testBit(data[0], 0);
                final boolean isJin = testBit(flags, 6);
                final float weightKg;
                if (isLbs) weightKg = (rawWeight / 100f) * 0.45359237f;
                else if (isJin) weightKg = (rawWeight / 100f) * 0.5f;
                else weightKg = rawWeight / 200f;
                // Bit 1 of the flags: the packet also carries bio-impedance (bytes 9-10).
                final boolean hasImpedance = testBit(flags, 1);
                int impedance = hasImpedance ? BLETypeConversions.toUint16(data, 9) : 0;
                // 0xFFFx values are the scale's "could not measure" codes (socks, dry feet...)
                if (impedance >= 3000) impedance = 0;
                LOG.info("Mi scale reading: {} kg ({}), impedance {} (ctrl {} {}), scale time {}",
                        weightKg, isLbs ? "lb" : (isJin ? "jin" : "kg"), impedance,
                        String.format("%02x", data[0]), String.format("%02x", flags), date);
                // The scale stamps each weigh-in once (bytes 2-8) and repeats that stamp in the
                // follow-up packets of the same weigh-in (e.g. the one adding impedance); a new
                // step-on gets a new stamp even when the scale's clock was never set.
                final String weighInKey = GB.hexdump(data, 2, 7);
                handleWeightInfo(date, weightKg, impedance, weighInKey);
            }

            return true;
        }

        return false;
    }

    private boolean testBit(final byte value, final int offset) {
        return ((value >> offset) & 1) == 1;
    }

    private void handleDeviceInfo(final DeviceInfo info) {
        LOG.debug("Device info: {}", info);
        versionCmd.hwVersion = info.getHardwareRevision();
        versionCmd.fwVersion = info.getSoftwareRevision();
        handleGBDeviceEvent(versionCmd);
    }

    /** Readings whose scale clock is further than this from the phone use the phone's time. */
    private static final long MAX_SCALE_CLOCK_DRIFT_MS = 10 * 60 * 1000L;
    /** A reading counts as "you" when within this of your last weight (or profile weight). */
    private static final float MIN_PERSON_TOLERANCE_KG = 5f;
    private static final float PERSON_TOLERANCE_FRACTION = 0.10f;

    /** Stamp of the weigh-in handled last, and the timestamp its weight was saved at (-1: not saved). */
    private String lastWeighInKey;
    private long lastWeighInTs = -1;

    private void handleWeightInfo(final Date scaleDate, final float weightKg, final int impedance, final String weighInKey) {
        // Remember the last weigh-in across reconnects, in case the scale sends it again.
        final android.content.SharedPreferences devPrefs =
                GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        if (lastWeighInKey == null) {
            lastWeighInKey = devPrefs.getString("miscale_last_weighin_key", null);
            lastWeighInTs = devPrefs.getLong("miscale_last_weighin_ts", -1);
        }
        final boolean sameWeighIn = weighInKey.equals(lastWeighInKey);
        if (sameWeighIn && lastWeighInTs < 0) {
            return; // already ignored (someone else)
        }
        // 1. Timestamp: Gadgetbridge never sets the scale's clock, so it is often wrong
        //    (readings then land on the wrong day and the weight chart looks empty).
        final long nowMs = System.currentTimeMillis();
        long ts = scaleDate.getTime();
        if (Math.abs(ts - nowMs) > MAX_SCALE_CLOCK_DRIFT_MS) {
            LOG.info("Mi scale clock is off by {} min; using the phone's time", (ts - nowMs) / 60000L);
            ts = nowMs;
        }

        try (DBHandler db = GBApplication.acquireDB()) {
            final MiScaleWeightSampleProvider provider = new MiScaleWeightSampleProvider(getDevice(), db.getDaoSession());
            final Long userId = DBHelper.getUser(db.getDaoSession()).getId();
            final Long deviceId = DBHelper.getDevice(getDevice(), db.getDaoSession()).getId();
            final ActivityUser user = new ActivityUser();

            final long sampleTs;
            if (sameWeighIn) {
                // Follow-up packet of a weigh-in already saved: only add body composition.
                sampleTs = lastWeighInTs;
            } else {
                lastWeighInKey = weighInKey;
                lastWeighInTs = -1;

                // 2. Whose reading is it? Several phones may be near a shared scale. Keep it only
                //    when it is close to this phone's person: their last weight on this scale,
                //    or the weight in "About you" for the very first reading.
                final MiScaleWeightSample last = provider.getLatestSample();
                final float reference = last != null ? last.getWeightKg() : user.getWeightKg();
                final float tolerance = Math.max(MIN_PERSON_TOLERANCE_KG, reference * PERSON_TOLERANCE_FRACTION);
                if (reference > 0 && Math.abs(weightKg - reference) > tolerance) {
                    LOG.info("Mi scale: {} kg is more than {} kg from this user's {} kg; ignoring (someone else)",
                            weightKg, tolerance, reference);
                    GB.toast("Scale: ignored " + formatWeight(weightKg) + " (not you?)",
                            Toast.LENGTH_SHORT, GB.INFO);
                    return;
                }

                // Every step-on is its own weigh-in. Two within the same second would share a
                // timestamp (the database key), so nudge the later one.
                long t = ts;
                while (!provider.getAllSamples(t, t).isEmpty()) t += 1000L;
                provider.addSample(new MiScaleWeightSample(t, deviceId, userId, weightKg));
                GB.toast(formatWeight(weightKg), Toast.LENGTH_SHORT, GB.INFO);
                LOG.info("Mi scale: saved weigh-in {} at {}", weighInKey, new Date(t));
                lastWeighInTs = t;
                sampleTs = t;
                devPrefs.edit().putString("miscale_last_weighin_key", weighInKey)
                        .putLong("miscale_last_weighin_ts", t).apply();
            }

            // 3. Body composition from the impedance and the "About you" profile.
            if (impedance > 0) {
                saveBodyComposition(db, user, deviceId, userId, sampleTs, weightKg, impedance);
            }
        } catch (final Exception e) {
            LOG.error("Error saving weight sample", e);
        }
    }

    /** Weight in the unit chosen under Settings > Weight unit. */
    private String formatWeight(final double kg) {
        return nodomain.freeyourgadget.gadgetbridge.model.WeightUnit.Companion.formatWeight(
                getContext(), kg, GBApplication.getPrefs().getWeightUnit());
    }

    /** Body-composition mass in the chosen unit, one decimal ("122.5 lb"). */
    private String formatMass(final double kg) {
        final nodomain.freeyourgadget.gadgetbridge.model.WeightUnit unit = GBApplication.getPrefs().getWeightUnit();
        if (unit == nodomain.freeyourgadget.gadgetbridge.model.WeightUnit.POUND
                || unit == nodomain.freeyourgadget.gadgetbridge.model.WeightUnit.STONE) {
            return String.format(Locale.ROOT, "%.1f lb", kg / 0.45359237);
        }
        if (unit == nodomain.freeyourgadget.gadgetbridge.model.WeightUnit.JIN) {
            return String.format(Locale.ROOT, "%.1f jin", kg * 2);
        }
        return String.format(Locale.ROOT, "%.1f kg", kg);
    }

    private void saveBodyComposition(final DBHandler db, final ActivityUser user, final Long deviceId,
                                     final Long userId, final long ts, final float weightKg, final int impedance) {
        final int gender = user.getGender();
        if (gender != ActivityUser.GENDER_FEMALE && gender != ActivityUser.GENDER_MALE) {
            LOG.info("Mi scale: body composition needs sex set to male or female in 'About you'; skipping");
            return;
        }
        final double height = user.getHeightCm();
        final double age = user.getAge();
        if (!MiScaleBodyMetrics.inputsValid(weightKg, height, age, impedance)) {
            LOG.info("Mi scale: body composition inputs out of range (w={}, h={}, age={}, imp={})",
                    weightKg, height, age, impedance);
            return;
        }
        final MiScaleBodyMetrics m = new MiScaleBodyMetrics(weightKg, height, age,
                gender == ActivityUser.GENDER_FEMALE, impedance);

        final GenericMetricSampleProvider metrics = new GenericMetricSampleProvider(getDevice(), db.getDaoSession());
        final double[][] values = {
                {MiScaleBodyMetrics.METRIC_IMPEDANCE, impedance},
                {MiScaleBodyMetrics.METRIC_FAT_PERCENT, m.getFatPercentage()},
                {MiScaleBodyMetrics.METRIC_WATER_PERCENT, m.getWaterPercentage()},
                {MiScaleBodyMetrics.METRIC_MUSCLE_KG, m.getMuscleMass()},
                {MiScaleBodyMetrics.METRIC_BONE_KG, m.getBoneMass()},
                {MiScaleBodyMetrics.METRIC_VISCERAL_FAT, m.getVisceralFat()},
                {MiScaleBodyMetrics.METRIC_BMR_KCAL, m.getBMR()},
                {MiScaleBodyMetrics.METRIC_BMI, m.getBMI()},
                {MiScaleBodyMetrics.METRIC_PROTEIN_PERCENT, m.getProteinPercentage()},
                {MiScaleBodyMetrics.METRIC_METABOLIC_AGE, m.getMetabolicAge()},
                {MiScaleBodyMetrics.METRIC_LEAN_MASS_KG, m.getLeanMassKg()},
        };
        for (double[] v : values) {
            metrics.addSample(new GenericMetricSample(ts, deviceId, userId, (int) v[0], v[1], null));
        }
        final String summary = String.format(Locale.ROOT,
                "Body fat %.1f%%, muscle %s, water %.1f%%, bone %s, visceral fat %.0f, BMR %.0f kcal",
                m.getFatPercentage(), formatMass(m.getMuscleMass()), m.getWaterPercentage(),
                formatMass(m.getBoneMass()), m.getVisceralFat(), m.getBMR());
        LOG.info("Mi scale body composition: {}", summary);
        GB.toast(summary, Toast.LENGTH_LONG, GB.INFO);
    }

    @Override
    public boolean useAutoConnect() {
        return false;
    }
}
