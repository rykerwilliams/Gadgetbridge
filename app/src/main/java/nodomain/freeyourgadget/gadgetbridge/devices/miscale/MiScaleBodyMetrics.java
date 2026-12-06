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
package nodomain.freeyourgadget.gadgetbridge.devices.miscale;

/**
 * Body-composition estimates for the Mi Body Composition Scale 2 (XMTZC05HM), from
 * weight + bio-impedance + the user's height, age and sex.
 *
 * Ported from Xiaomi_Scale_Body_Metrics.py in RobertWojtowicz/miscale2garmin (GPLv3),
 * itself based on the community reverse-engineering of the Mi Fit algorithm. These
 * are the same estimates the Xiaomi app shows; they are not medical measurements.
 */
public final class MiScaleBodyMetrics {
    /** Private GenericMetricSample types (stored next to each weight sample). */
    public static final int METRIC_IMPEDANCE = 2000;
    public static final int METRIC_FAT_PERCENT = 2001;
    public static final int METRIC_WATER_PERCENT = 2002;
    public static final int METRIC_MUSCLE_KG = 2003;
    public static final int METRIC_BONE_KG = 2004;
    public static final int METRIC_VISCERAL_FAT = 2005;
    public static final int METRIC_BMR_KCAL = 2006;
    public static final int METRIC_BMI = 2007;
    public static final int METRIC_PROTEIN_PERCENT = 2008;
    public static final int METRIC_METABOLIC_AGE = 2009;
    public static final int METRIC_LEAN_MASS_KG = 2010;

    private final double weight;
    private final double height;
    private final double age;
    private final boolean female;
    private final double impedance;

    public MiScaleBodyMetrics(double weightKg, double heightCm, double ageYears, boolean female, double impedance) {
        this.weight = weightKg;
        this.height = heightCm;
        this.age = ageYears;
        this.female = female;
        this.impedance = impedance;
    }

    /** Same input limits as the reference implementation. */
    public static boolean inputsValid(double weightKg, double heightCm, double ageYears, double impedance) {
        return weightKg >= 10 && weightKg <= 200 && heightCm > 0 && heightCm <= 220
                && ageYears > 0 && ageYears <= 99 && impedance > 0 && impedance <= 3000;
    }

    private static double clamp(double value, double min, double max) {
        return value < min ? min : (value > max ? max : value);
    }

    public double getLBMCoefficient() {
        double lbm = (height * 9.058 / 100) * (height / 100);
        lbm += weight * 0.32 + 12.226;
        lbm -= impedance * 0.0068;
        lbm -= age * 0.0542;
        return lbm;
    }

    public double getBMR() {
        double bmr;
        if (female) {
            bmr = 864.6 + weight * 10.2036;
            bmr -= height * 0.39336;
            bmr -= age * 6.204;
        } else {
            bmr = 877.8 + weight * 14.916;
            bmr -= height * 0.726;
            bmr -= age * 8.976;
        }
        if (female && bmr > 2996) bmr = 5000;
        else if (!female && bmr > 2322) bmr = 5000;
        return clamp(bmr, 500, 10000);
    }

    public double getFatPercentage() {
        final double constant;
        if (female && age <= 49) constant = 9.25;
        else if (female) constant = 7.25;
        else constant = 0.8;

        final double lbm = getLBMCoefficient();
        double coefficient;
        if (!female && weight < 61) {
            coefficient = 0.98;
        } else if (female && weight > 60) {
            coefficient = 0.96;
            if (height > 160) coefficient *= 1.03;
        } else if (female && weight < 50) {
            coefficient = 1.02;
            if (height > 160) coefficient *= 1.03;
        } else {
            coefficient = 1.0;
        }
        double fat = (1.0 - (((lbm - constant) * coefficient) / weight)) * 100;
        if (fat > 63) fat = 75;
        return clamp(fat, 5, 75);
    }

    public double getWaterPercentage() {
        double water = (100 - getFatPercentage()) * 0.7;
        final double coefficient = water <= 50 ? 1.02 : 0.98;
        if (water * coefficient >= 65) water = 75;
        return clamp(water * coefficient, 35, 75);
    }

    public double getBoneMass() {
        final double base = female ? 0.245691014 : 0.18016894;
        double bone = (base - (getLBMCoefficient() * 0.05158)) * -1;
        if (bone > 2.2) bone += 0.1;
        else bone -= 0.1;
        if (female && bone > 5.1) bone = 8;
        else if (!female && bone > 5.2) bone = 8;
        return clamp(bone, 0.5, 8);
    }

    public double getMuscleMass() {
        double muscle = weight - ((getFatPercentage() * 0.01) * weight) - getBoneMass();
        if (female && muscle >= 84) muscle = 120;
        else if (!female && muscle >= 93.5) muscle = 120;
        return clamp(muscle, 10, 120);
    }

    public double getVisceralFat() {
        double vfal;
        if (female) {
            if (weight > (13 - (height * 0.5)) * -1) {
                final double subsubcalc = ((height * 1.45) + (height * 0.1158) * height) - 120;
                final double subcalc = weight * 500 / subsubcalc;
                vfal = (subcalc - 6) + (age * 0.07);
            } else {
                final double subcalc = 0.691 + (height * -0.0024) + (height * -0.0024);
                vfal = (((height * 0.027) - (subcalc * weight)) * -1) + (age * 0.07) - age;
            }
        } else {
            if (height < weight * 1.6) {
                final double subcalc = ((height * 0.4) - (height * (height * 0.0826))) * -1;
                vfal = ((weight * 305) / (subcalc + 48)) - 2.9 + (age * 0.15);
            } else {
                final double subcalc = 0.765 + height * -0.0015;
                vfal = (((height * 0.143) - (weight * subcalc)) * -1) + (age * 0.15) - 5.0;
            }
        }
        return clamp(vfal, 1, 50);
    }

    public double getBMI() {
        return clamp(weight / ((height / 100) * (height / 100)), 10, 90);
    }

    public double getProteinPercentage() {
        double protein = (getMuscleMass() / weight) * 100;
        protein -= getWaterPercentage();
        return clamp(protein, 5, 32);
    }

    public double getMetabolicAge() {
        final double metabolicAge;
        if (female) {
            metabolicAge = (height * -1.1165) + (weight * 1.5784) + (age * 0.4615) + (impedance * 0.0415) + 83.2548;
        } else {
            metabolicAge = (height * -0.7471) + (weight * 0.9161) + (age * 0.4184) + (impedance * 0.0517) + 54.2267;
        }
        return clamp(metabolicAge, 15, 80);
    }

    /** Fat-free mass in kg (weight minus estimated fat). */
    public double getLeanMassKg() {
        return weight * (1 - getFatPercentage() / 100);
    }
}
