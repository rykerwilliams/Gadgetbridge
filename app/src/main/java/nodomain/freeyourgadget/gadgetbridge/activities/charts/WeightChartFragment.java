/*  Copyright (C) 2024 Severin von Wnuck-Lipinski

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
package nodomain.freeyourgadget.gadgetbridge.activities.charts;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.github.mikephil.charting.animation.Easing;
import com.github.mikephil.charting.charts.Chart;
import com.github.mikephil.charting.charts.LineChart;
import com.github.mikephil.charting.components.LimitLine;
import com.github.mikephil.charting.components.XAxis;
import com.github.mikephil.charting.components.YAxis;
import com.github.mikephil.charting.data.Entry;
import com.github.mikephil.charting.data.LineData;
import com.github.mikephil.charting.data.LineDataSet;
import com.github.mikephil.charting.formatter.ValueFormatter;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler;
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.devices.miscale.MiScaleBodyMetrics;
import nodomain.freeyourgadget.gadgetbridge.entities.Device;
import nodomain.freeyourgadget.gadgetbridge.entities.GenericMetricSample;
import nodomain.freeyourgadget.gadgetbridge.entities.GenericMetricSampleDao;
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator;
import nodomain.freeyourgadget.gadgetbridge.devices.TimeSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser;
import nodomain.freeyourgadget.gadgetbridge.model.WeightSample;
import nodomain.freeyourgadget.gadgetbridge.model.WeightUnit;
import nodomain.freeyourgadget.gadgetbridge.util.DateTimeUtils;
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs;

public class WeightChartFragment extends AbstractChartFragment<WeightChartFragment.WeightChartsData> {
    private int colorBackground;
    private int colorSecondaryText;

    private int totalDays;
    private WeightUnit weightUnit = WeightUnit.KILOGRAM;
    private int weightTargetKg;

    private LineChart chart;
    private TextView textTimeSpan;
    private TextView textWeightLatest;
    private TextView textWeightTarget;
    private View bodyCompContainer;
    private TextView bodyCompTitle;
    private final TextView[] bodyCompValues = new TextView[6];

    private static final int FAT_LINE_COLOR = 0xFFFF9800;

    @Override
    public String getTitle() {
        return getString(R.string.menuitem_weight);
    }

    @Override
    protected void init() {
        GBPrefs prefs = GBApplication.getPrefs();

        colorBackground = GBApplication.getBackgroundColor(requireContext());
        colorSecondaryText = GBApplication.getSecondaryTextColor(requireContext());

        if (prefs.getBoolean("charts_range", true))
            totalDays = 30;
        else
            totalDays = 7;

        weightUnit = prefs.getWeightUnit();

        weightTargetKg = prefs.getInt(ActivityUser.PREF_USER_GOAL_WEIGHT_KG, ActivityUser.defaultUserGoalWeightKg);
    }

    @Override
    protected boolean isSingleDay() {
        return false;
    }

    @Override
    protected WeightChartsData refreshInBackground(ChartsHost chartsHost, DBHandler db, GBDevice device) {
        long tsStart = getTSStart() * 1000L;
        long tsEnd = getTSEnd() * 1000L;

        DeviceCoordinator coordinator = device.getDeviceCoordinator();
        TimeSampleProvider<? extends WeightSample> provider = coordinator.getWeightSampleProvider(device, db.getDaoSession());
        List<? extends WeightSample> samples = provider.getAllSamples(tsStart, tsEnd);
        WeightSample latestSample = provider.getLatestSample();

        // Body composition (Mi Body Composition Scale): body-fat trend and the latest values.
        List<GenericMetricSample> fatSamples = new ArrayList<>();
        Map<Integer, Double> latestComp = new HashMap<>();
        long latestCompTs = 0;
        try {
            Device dbDevice = DBHelper.findDevice(device, db.getDaoSession());
            if (dbDevice != null) {
                GenericMetricSampleDao dao = db.getDaoSession().getGenericMetricSampleDao();
                fatSamples = dao.queryBuilder().where(
                        GenericMetricSampleDao.Properties.DeviceId.eq(dbDevice.getId()),
                        GenericMetricSampleDao.Properties.MetricType.eq(MiScaleBodyMetrics.METRIC_FAT_PERCENT),
                        GenericMetricSampleDao.Properties.Timestamp.between(tsStart, tsEnd)
                ).orderAsc(GenericMetricSampleDao.Properties.Timestamp).list();
                List<GenericMetricSample> latestFat = dao.queryBuilder().where(
                        GenericMetricSampleDao.Properties.DeviceId.eq(dbDevice.getId()),
                        GenericMetricSampleDao.Properties.MetricType.eq(MiScaleBodyMetrics.METRIC_FAT_PERCENT)
                ).orderDesc(GenericMetricSampleDao.Properties.Timestamp).limit(1).list();
                if (!latestFat.isEmpty()) {
                    latestCompTs = latestFat.get(0).getTimestamp();
                    for (GenericMetricSample m : dao.queryBuilder().where(
                            GenericMetricSampleDao.Properties.DeviceId.eq(dbDevice.getId()),
                            GenericMetricSampleDao.Properties.Timestamp.eq(latestCompTs)
                    ).list()) {
                        latestComp.put(m.getMetricType(), m.getMetricScore());
                    }
                }
            }
        } catch (Exception e) {
            // no body composition for this device
        }

        WeightChartsData data = createChartsData(samples, latestSample, fatSamples);
        data.latestComp = latestComp;
        data.latestCompTs = latestCompTs;
        return data;
    }

    @Override
    protected void renderCharts() {
        chart.animateX(ANIM_TIME, Easing.EaseInOutQuart);
    }

    @Override
    protected void setupLegend(Chart<?> chart) {}

    @Override
    protected void updateChartsnUIThread(WeightChartsData chartsData) {
        chart.setData(null); // workaround for https://github.com/PhilJay/MPAndroidChart/issues/2317
        chart.getXAxis().setValueFormatter(chartsData.getXValueFormatter());
        chart.getXAxis().setAvoidFirstLastClipping(true);
        chart.setData(chartsData.getData());
        textTimeSpan.setText(DateTimeUtils.formatDaysUntil(totalDays, getTSEnd()));

        WeightSample latestSample = chartsData.getLatestSample();
        if (latestSample != null)
            textWeightLatest.setText(formatWeight(weightFromKg(latestSample.getWeightKg())));

        textWeightTarget.setText(formatWeight(weightFromKg(weightTargetKg)));

        chart.getAxisRight().setEnabled(chartsData.hasFat);
        Map<Integer, Double> comp = chartsData.latestComp;
        if (comp == null || comp.isEmpty()) {
            bodyCompContainer.setVisibility(View.GONE);
            return;
        }
        bodyCompContainer.setVisibility(View.VISIBLE);
        bodyCompTitle.setText("Body composition \u00b7 " + java.text.DateFormat.getDateTimeInstance(
                        java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(new java.util.Date(chartsData.latestCompTs)));
        bodyCompValues[0].setText(fmt(comp.get(MiScaleBodyMetrics.METRIC_FAT_PERCENT), "%.1f%%"));
        bodyCompValues[1].setText(mass(comp.get(MiScaleBodyMetrics.METRIC_MUSCLE_KG)));
        bodyCompValues[2].setText(fmt(comp.get(MiScaleBodyMetrics.METRIC_WATER_PERCENT), "%.1f%%"));
        bodyCompValues[3].setText(mass(comp.get(MiScaleBodyMetrics.METRIC_BONE_KG)));
        bodyCompValues[4].setText(fmt(comp.get(MiScaleBodyMetrics.METRIC_VISCERAL_FAT), "%.0f"));
        bodyCompValues[5].setText(fmt(comp.get(MiScaleBodyMetrics.METRIC_BMR_KCAL), "%.0f kcal"));
    }

    private static String fmt(Double v, String format) {
        return v == null ? "-" : String.format(Locale.getDefault(), format, v);
    }

    private String mass(Double kg) {
        if (kg == null) return "-";
        switch (weightUnit) {
            case POUND:
            case STONE:
                return String.format(Locale.getDefault(), "%.1f lb", kg / 0.45359237);
            case JIN:
                return String.format(Locale.getDefault(), "%.1f jin", kg * 2);
            default:
                return String.format(Locale.getDefault(), "%.1f kg", kg);
        }
    }

    @Override
    protected int getTSStart() {
        return DateTimeUtils.shiftDays(getTSEnd(), -totalDays + 1);
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View rootView = inflater.inflate(R.layout.fragment_weightchart, container, false);

        chart = rootView.findViewById(R.id.weight_chart);
        textTimeSpan = rootView.findViewById(R.id.weight_time_span_text);
        textWeightLatest = rootView.findViewById(R.id.weight_latest_text);
        textWeightTarget = rootView.findViewById(R.id.weight_target_text);
        bodyCompContainer = rootView.findViewById(R.id.bodycomp_container);
        bodyCompTitle = rootView.findViewById(R.id.bodycomp_title);
        int[] ids = {R.id.bodycomp_value_0, R.id.bodycomp_value_1, R.id.bodycomp_value_2,
                R.id.bodycomp_value_3, R.id.bodycomp_value_4, R.id.bodycomp_value_5};
        for (int i = 0; i < ids.length; i++) bodyCompValues[i] = rootView.findViewById(ids[i]);

        configureBarLineChartDefaults(chart);
        chart.setBackgroundColor(colorBackground);
        chart.getDescription().setEnabled(false);
        chart.getLegend().setEnabled(false);
        chart.getAxisRight().setEnabled(false);
        chart.getAxisRight().setTextColor(FAT_LINE_COLOR);
        chart.getAxisRight().setDrawGridLines(false);
        chart.getAxisRight().setValueFormatter(new ValueFormatter() {
            @Override
            public String getFormattedValue(float value) {
                return String.format(Locale.getDefault(), "%.0f%%", value);
            }
        });
        chart.setDoubleTapToZoomEnabled(false);

        LimitLine targetLine = new LimitLine(weightFromKg(weightTargetKg));
        targetLine.setTextColor(colorSecondaryText);

        XAxis xAxis = chart.getXAxis();
        xAxis.setTextColor(colorSecondaryText);
        xAxis.setDrawLabels(true);
        xAxis.setDrawLimitLinesBehindData(true);

        YAxis yAxis = chart.getAxisLeft();
        yAxis.setTextColor(colorSecondaryText);
        yAxis.addLimitLine(targetLine);
        yAxis.setDrawGridLines(true);

        refresh();

        return rootView;
    }

    private WeightChartsData createChartsData(List<? extends WeightSample> samples, WeightSample latestSample,
                                              List<GenericMetricSample> fatSamples) {
        List<Entry> entries = new ArrayList<>();
        TimestampTranslation tsTranslation = new TimestampTranslation();

        for (WeightSample sample : samples) {
            int tsSeconds = (int)(sample.getTimestamp() / 1000L);
            float weight = weightFromKg(sample.getWeightKg());

            entries.add(new Entry(tsTranslation.shorten(tsSeconds), weight));
        }

        LineDataSet dataSet = new LineDataSet(entries, getString(R.string.menuitem_weight));
        dataSet.setLineWidth(2.2f);
        dataSet.setMode(LineDataSet.Mode.HORIZONTAL_BEZIER);
        dataSet.setCubicIntensity(0.1f);
        dataSet.setCircleRadius(5);
        dataSet.setDrawCircleHole(false);
        dataSet.setDrawValues(true);
        dataSet.setValueTextSize(10);
        dataSet.setValueTextColor(colorSecondaryText);
        dataSet.setValueFormatter(new ValueFormatter() {
            @Override
            public String getPointLabel(Entry entry) {
                return formatWeight(entry.getY());
            }
        });

        LineData lineData = new LineData(dataSet);
        boolean hasFat = false;
        if (!fatSamples.isEmpty()) {
            List<Entry> fatEntries = new ArrayList<>();
            for (GenericMetricSample f : fatSamples) {
                fatEntries.add(new Entry(tsTranslation.shorten((int) (f.getTimestamp() / 1000L)), (float) f.getMetricScore()));
            }
            LineDataSet fatSet = new LineDataSet(fatEntries, "Body fat %");
            fatSet.setAxisDependency(YAxis.AxisDependency.RIGHT);
            fatSet.setColor(FAT_LINE_COLOR);
            fatSet.setCircleColor(FAT_LINE_COLOR);
            fatSet.setLineWidth(1.6f);
            fatSet.enableDashedLine(12f, 8f, 0f);
            fatSet.setCircleRadius(3);
            fatSet.setDrawCircleHole(false);
            fatSet.setDrawValues(false);
            fatSet.setMode(LineDataSet.Mode.HORIZONTAL_BEZIER);
            fatSet.setCubicIntensity(0.1f);
            lineData.addDataSet(fatSet);
            hasFat = true;
        }

        WeightChartsData data = new WeightChartsData(lineData, tsTranslation, latestSample);
        data.hasFat = hasFat;
        return data;
    }

    private float weightFromKg(float weight) {
        return (float) WeightUnit.Companion.convertWeight(weight, weightUnit);
    }

    private String formatWeight(float convertedWeight) {
        return WeightUnit.Companion.formatConvertedWeight(requireContext(), convertedWeight, weightUnit);
    }

    protected static class WeightChartsData extends DefaultChartsData<LineData> {
        private final WeightSample latestSample;
        boolean hasFat;
        Map<Integer, Double> latestComp;
        long latestCompTs;

        public WeightChartsData(LineData lineData, TimestampTranslation tsTranslation, WeightSample latestSample) {
            super(lineData, new DateFormatter(tsTranslation));

            this.latestSample = latestSample;
        }

        private WeightSample getLatestSample() {
            return latestSample;
        }
    }

    private static class DateFormatter extends ValueFormatter {
        private TimestampTranslation translation;
        private SimpleDateFormat format = new SimpleDateFormat("dd.MM.");
        private Calendar calendar = GregorianCalendar.getInstance();

        public DateFormatter(TimestampTranslation translation) {
            this.translation = translation;
        }

        @Override
        public String getFormattedValue(float value) {
            calendar.clear();
            calendar.setTimeInMillis(translation.toOriginalValue((int)value) * 1000L);

            return format.format(calendar.getTime());
        }
    }
}
