/*
 * Copyright 2016 - 2018 Anton Tananaev (anton@traccar.org)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.traccar.reports.core;

/**
 * Configuration of the trips, stops and summary calculations, besides the {@link
 * org.traccar.reports.model.TripsConfig}. In the server these come from event.motion.speedThreshold,
 * event.motion.ralentiThreshold and processing.engineHours.enable.
 */
public class ReportSettings {

    private final double speedThreshold;
    private final double ralentiThreshold;
    private final boolean engineHoursEnabled;

    public ReportSettings(double speedThreshold, double ralentiThreshold, boolean engineHoursEnabled) {
        this.speedThreshold = speedThreshold;
        this.ralentiThreshold = ralentiThreshold;
        this.engineHoursEnabled = engineHoursEnabled;
    }

    /** Below this speed (knots) a position with the ignition on counts as idle. */
    public double getSpeedThreshold() {
        return speedThreshold;
    }

    /** Gaps (milliseconds) longer than this never count as idle time. */
    public double getRalentiThreshold() {
        return ralentiThreshold;
    }

    /** Fallback that counts engine hours from the ignition when positions have no hours attribute. */
    public boolean getEngineHoursEnabled() {
        return engineHoursEnabled;
    }

}
