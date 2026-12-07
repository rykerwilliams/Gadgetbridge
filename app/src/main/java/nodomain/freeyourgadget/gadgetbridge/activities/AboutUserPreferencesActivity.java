/*  Copyright (C) 2020-2024 Andreas Shimokawa, José Rebelo, Petr Vaněk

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
package nodomain.freeyourgadget.gadgetbridge.activities;

import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_ACTIVETIME_MINUTES;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_CALORIES_BURNT;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_DATE_OF_BIRTH;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_DISTANCE_METERS;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_GENDER;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_GOAL_FAT_BURN_TIME_MINUTES;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_GOAL_STANDING_TIME_HOURS;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_GOAL_WEIGHT_KG;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_HEIGHT_CM;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_NAME;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_SLEEP_DURATION_MINUTES;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_STEPS_GOAL;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_STEP_LENGTH_CM;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_WEIGHT_KG;

import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceManager;

public class AboutUserPreferencesActivity extends AbstractSettingsActivityV2 {
    private static final Logger LOG = LoggerFactory.getLogger(AboutUserPreferencesActivity.class);

    @Override
    protected PreferenceFragmentCompat newFragment() {
        return new AboutUserPreferencesFragment();
    }

    public static class AboutUserPreferencesFragment extends AbstractPreferenceFragment {
        @Override
        public void onCreatePreferences(final Bundle savedInstanceState, final String rootKey) {
            setPreferencesFromResource(R.xml.about_user, rootKey);

            addPreferenceHandlerFor(PREF_USER_NAME, true, false);
            addPreferenceHandlerFor(PREF_USER_DATE_OF_BIRTH, true, false);
            addPreferenceHandlerFor(PREF_USER_HEIGHT_CM, true, true);
            addPreferenceHandlerFor(PREF_USER_WEIGHT_KG, true, false);
            addPreferenceHandlerFor(PREF_USER_GENDER, true, false);
            addPreferenceHandlerFor(PREF_USER_STEPS_GOAL, true, true);
            addPreferenceHandlerFor(PREF_USER_CALORIES_BURNT, true, true);
            addPreferenceHandlerFor(PREF_USER_GOAL_WEIGHT_KG, true, true);
            addPreferenceHandlerFor(PREF_USER_GOAL_STANDING_TIME_HOURS, true, true);
            addPreferenceHandlerFor(PREF_USER_GOAL_FAT_BURN_TIME_MINUTES, true, true);
            addPreferenceHandlerFor(PREF_USER_SLEEP_DURATION_MINUTES, false, true);
            addPreferenceHandlerFor(PREF_USER_STEP_LENGTH_CM, false, true);
            addPreferenceHandlerFor(PREF_USER_DISTANCE_METERS, false, true);

            setInputTypeFor(PREF_USER_HEIGHT_CM, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_WEIGHT_KG, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_STEPS_GOAL, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_GOAL_WEIGHT_KG, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_GOAL_STANDING_TIME_HOURS, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_GOAL_FAT_BURN_TIME_MINUTES, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_SLEEP_DURATION_MINUTES, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_CALORIES_BURNT, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_ACTIVETIME_MINUTES, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_STEP_LENGTH_CM, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_DISTANCE_METERS, InputType.TYPE_CLASS_NUMBER);

            // Weights follow Settings > Weight unit (stored in kg either way).
            setupPoundsFor(PREF_USER_WEIGHT_KG, "Weight in lb", true, false);
            setupPoundsFor(PREF_USER_GOAL_WEIGHT_KG, "Target weight in lb", true, true);

            // Height and step length follow Settings > Distance unit (stored in cm either way).
            setupImperialLengthFor(PREF_USER_HEIGHT_CM, "Height (ft' in\")", true, true, true);
            setupImperialLengthFor(PREF_USER_STEP_LENGTH_CM, "Step length in inches", false, false, true);
        }

        private static final double CM_PER_INCH = 2.54;

        private void setupImperialLengthFor(final String key, final String title, final boolean feetAndInches,
                                            final boolean sendToDevice, final boolean refreshDeviceList) {
            if (GBApplication.getPrefs().getDistanceUnit() != nodomain.freeyourgadget.gadgetbridge.model.DistanceUnit.IMPERIAL) {
                return;
            }
            final androidx.preference.EditTextPreference pref = findPreference(key);
            if (pref == null) return;
            final String inKey = key + "_in_display";
            final android.content.SharedPreferences sp = GBApplication.getPrefs().getPreferences();

            pref.setTitle(title);
            pref.setSummaryProvider(p -> formatInches(inchesFor(sp, inKey, pref.getText()), feetAndInches));
            pref.setOnBindEditTextListener(et -> {
                et.setFilters(new android.text.InputFilter[0]);
                et.setInputType(feetAndInches ? InputType.TYPE_CLASS_TEXT : InputType.TYPE_CLASS_NUMBER);
                et.setHint(feetAndInches ? "e.g. 5'10\"" : "e.g. 30");
                et.setText(formatInches(inchesFor(sp, inKey, pref.getText()), feetAndInches));
                et.setSelection(et.getText().length());
            });
            pref.setOnPreferenceChangeListener((preference, newVal) -> {
                final long inches = parseInches(newVal.toString(), feetAndInches);
                if (inches <= 0) {
                    LOG.warn("Invalid length '{}'", newVal);
                    return false;
                }
                sp.edit().putString(inKey, String.valueOf(inches)).apply();
                pref.setText(String.valueOf(Math.round(inches * CM_PER_INCH))); // stored in cm
                if (sendToDevice) {
                    GBApplication.deviceService().onSendConfiguration(key);
                }
                if (refreshDeviceList) {
                    LocalBroadcastManager.getInstance(requireActivity().getApplicationContext())
                            .sendBroadcast(new Intent(DeviceManager.ACTION_REFRESH_DEVICELIST));
                }
                return false; // already stored (in cm)
            });
        }

        /** Accepts 5'10", 5' 10, 5 10, 5ft 10in, or a plain number of inches (or feet if 8 or less). */
        static long parseInches(final String text, final boolean feetAndInches) {
            final String t = text.trim().toLowerCase(java.util.Locale.ROOT);
            final java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("^(\\d+)\\s*(?:'|’|ft|feet|\\s)\\s*(\\d+(?:\\.\\d+)?)?\\s*(?:\"|”|in|inches)?$").matcher(t);
            try {
                if (feetAndInches && m.matches()) {
                    final long feet = Long.parseLong(m.group(1));
                    final double in = m.group(2) == null ? 0 : Double.parseDouble(m.group(2));
                    return Math.round(feet * 12 + in);
                }
                final double v = Double.parseDouble(t.replaceAll("[^0-9.]", ""));
                if (feetAndInches && v <= 8) return Math.round(v * 12); // "6" = six feet
                return Math.round(v);
            } catch (final Exception e) {
                return -1;
            }
        }

        private static long inchesFor(final android.content.SharedPreferences sp, final String inKey, final String cmText) {
            try {
                final long cm = Long.parseLong(cmText.trim());
                final String typed = sp.getString(inKey, null);
                if (typed != null && Math.round(Long.parseLong(typed) * CM_PER_INCH) == cm) {
                    return Long.parseLong(typed);
                }
                return Math.round(cm / CM_PER_INCH);
            } catch (final Exception e) {
                return -1;
            }
        }

        private static String formatInches(final long inches, final boolean feetAndInches) {
            if (inches <= 0) return "";
            if (!feetAndInches) return inches + "\"";
            return (inches / 12) + "' " + (inches % 12) + "\"";
        }

        private static final double KG_PER_LB = 0.45359237;

        private void setupPoundsFor(final String key, final String title,
                                    final boolean sendToDevice, final boolean refreshDeviceList) {
            if (GBApplication.getPrefs().getWeightUnit() != nodomain.freeyourgadget.gadgetbridge.model.WeightUnit.POUND) {
                return;
            }
            final androidx.preference.EditTextPreference pref = findPreference(key);
            if (pref == null) return;
            final String lbKey = key + "_lb_display";
            final android.content.SharedPreferences sp = GBApplication.getPrefs().getPreferences();

            pref.setTitle(title);
            pref.setSummaryProvider(p -> poundsFor(sp, lbKey, pref.getText()));
            pref.setOnBindEditTextListener(et -> {
                et.setInputType(InputType.TYPE_CLASS_NUMBER);
                et.setText(poundsFor(sp, lbKey, pref.getText()));
                et.setSelection(et.getText().length());
            });
            pref.setOnPreferenceChangeListener((preference, newVal) -> {
                try {
                    final long lb = Math.round(Double.parseDouble(newVal.toString().trim()));
                    final long kg = Math.round(lb * KG_PER_LB);
                    sp.edit().putString(lbKey, String.valueOf(lb)).apply();
                    pref.setText(String.valueOf(kg)); // persisted in kg, as the rest of the app expects
                    if (sendToDevice) {
                        GBApplication.deviceService().onSendConfiguration(key);
                    }
                    if (refreshDeviceList) {
                        LocalBroadcastManager.getInstance(requireActivity().getApplicationContext())
                                .sendBroadcast(new Intent(DeviceManager.ACTION_REFRESH_DEVICELIST));
                    }
                } catch (final NumberFormatException e) {
                    LOG.warn("Invalid weight '{}'", newVal);
                }
                return false; // already stored (in kg)
            });
        }

        /** Pounds to show: what the user typed, if it still matches the stored kg. */
        private static String poundsFor(final android.content.SharedPreferences sp, final String lbKey, final String kgText) {
            try {
                final long kg = Long.parseLong(kgText.trim());
                final String typed = sp.getString(lbKey, null);
                if (typed != null && Math.round(Long.parseLong(typed) * KG_PER_LB) == kg) {
                    return typed;
                }
                return String.valueOf(Math.round(kg / KG_PER_LB));
            } catch (final Exception e) {
                return "";
            }
        }

        /**
         * @param prefKey           the pref key that changed
         * @param sendToDevice      notify all device support classes of the preference change
         * @param refreshDeviceList Ensure that the Control center is re-rendered when user preferences change
         */
        private void addPreferenceHandlerFor(final String prefKey,
                                             final boolean sendToDevice,
                                             final boolean refreshDeviceList) {
            final Preference pref = findPreference(prefKey);
            if (pref == null) {
                LOG.warn("Could not find preference {}", prefKey);
                return;
            }

            pref.setOnPreferenceChangeListener((preference, newVal) -> {
                if (sendToDevice) {
                    GBApplication.deviceService().onSendConfiguration(prefKey);
                }
                if (refreshDeviceList) {
                    final Intent refreshIntent = new Intent(DeviceManager.ACTION_REFRESH_DEVICELIST);
                    LocalBroadcastManager.getInstance(requireActivity().getApplicationContext()).sendBroadcast(refreshIntent);
                    return true;
                }
                return true;
            });
        }
    }
}
