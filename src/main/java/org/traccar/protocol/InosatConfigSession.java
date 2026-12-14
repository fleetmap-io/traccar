package org.traccar.protocol;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One configuration read of a unit, ported from the ConfigSaver (ConfigurationSaver.cs): each message from the unit
 * is answered with the request for the next part of its configuration, and what was read so far is saved in
 * bo_device_details at the same steps as before. Works for the 4.x protocol and for ICP units (open protocol).
 * No network or database here: messages in, messages out, rows through {@link Storage}.
 */
class InosatConfigSession {

    private static final Logger LOGGER = LoggerFactory.getLogger(InosatConfigSession.class);

    /** Saved as now() by the database. */
    static final Object NOW = new Object();

    interface Storage {
        /** Device id of the IMEI; throws when there is none. */
        long deviceId(String imei) throws Exception;

        void save(Map<String, Object> fields) throws Exception;
    }

    private static final Set<Integer> LOCATION_TYPES = new HashSet<>(
            Arrays.asList(1, 22, 23, 24, 25, 28, 30, 33, 37, 45, 46, 47, 48));
    private static final Set<Integer> OPEN_LOCATION_TYPES = new HashSet<>(
            Arrays.asList(0x24, 0x38, 0x39));

    private final boolean open;
    private final Storage storage;

    private String imei;
    private int version;
    private boolean roaming;
    private long deviceId = -1;
    private String saved;

    // 4.x
    private InosatConfig.Identification identification;
    private InosatConfig.General general;
    private InosatConfig.Gprs gprs;
    private InosatConfig.ExtraGprs extraGprs;
    private InosatConfig.Driving driving;
    private InosatConfig.Reset24h reset24h;
    private InosatConfig.ComPort comPort;
    private final List<String> rfids = new ArrayList<>();
    private InosatConfig.Vehicle vehicle;
    private String xpertFirmware;

    // ICP
    private InosatOpenConfig.Identification openIdentification;
    private InosatOpenConfig.General openGeneral;
    private InosatOpenConfig.Gprs openGprs;
    private InosatOpenConfig.Vehicle openVehicle;

    InosatConfigSession(boolean open, Storage storage) {
        this.open = open;
        this.storage = storage;
    }

    /** What was saved last (as the ConfigSaver logged it), null when nothing was saved. */
    String getSaved() {
        return saved;
    }

    long getDeviceId() {
        return deviceId;
    }

    String getImei() {
        return imei;
    }

    /**
     * Handles one unescaped message from the unit; returns the framed answer, or null when there is nothing to send.
     * Throws when the configuration cannot be saved (unknown IMEI, database error): the session is over.
     */
    byte[] handle(byte[] message) throws Exception {
        return open ? handleOpen(message) : handle4x(message);
    }

    private void log(String text) {
        LOGGER.info("imei:{} - {}", imei, text);
    }

    private byte[] request(int type) {
        return InosatConfig.frame(InosatConfig.request(version, type));
    }

    private byte[] xpert(int command) {
        return InosatConfig.frame(InosatConfig.xpertCommand(version, command, new byte[0]));
    }

    private byte[] handle4x(byte[] message) throws Exception {
        int type = message.length > 4 ? message[4] & 0xFF : -1;
        Object content;
        try {
            content = InosatConfig.decode(message);
        } catch (RuntimeException e) {
            log("undecoded type " + type + ": " + e.getMessage());
            if (type == InosatConfig.TYPE_DRIVING_V2) {
                // the unit may not support the V2 driving configuration, ask the V1 one
                return request(InosatConfig.OUT_GET_DRIVING);
            }
            return null;
        }
        switch (type) {
            case InosatConfig.TYPE_IDENTIFICATION:
                identification = (InosatConfig.Identification) content;
                imei = identification.gsmImei;
                version = identification.protocolVersion;
                roaming = (message[3] & 1) != 0;
                log("0. identification received, getting location");
                return request(InosatConfig.OUT_GET_LOCATION);
            case InosatConfig.TYPE_ROUTE_EXTRACTION_END:
                log("end of route ignored");
                return null;
            case InosatConfig.TYPE_GENERAL:
                general = (InosatConfig.General) content;
                log("2. general configuration received, getting GPRS configuration");
                return request(InosatConfig.OUT_GET_GPRS);
            case InosatConfig.TYPE_GPRS:
                gprs = (InosatConfig.Gprs) content;
                log("3. GPRS configuration received, getting extra GPRS configuration");
                return request(InosatConfig.OUT_GET_EXTRA_GPRS);
            case InosatConfig.TYPE_EXTRA_GPRS:
                extraGprs = (InosatConfig.ExtraGprs) content;
                log("4. extra GPRS configuration received, getting driving configuration");
                if (general != null && !hasDrivingConfiguration(general.firmwareVersion)) {
                    // old firmware may not answer the next request, save what was read so far
                    save("Minimum");
                }
                return request(InosatConfig.OUT_GET_DRIVING_V2);
            case InosatConfig.TYPE_DRIVING:
            case InosatConfig.TYPE_DRIVING_V2:
                driving = (InosatConfig.Driving) content;
                save("Basic--"); // some units do not answer the reset 24h request
                log("5. driving configuration received, getting reset 24h configuration");
                return request(InosatConfig.OUT_GET_RESET_24H);
            case InosatConfig.TYPE_RESET_24H:
                reset24h = (InosatConfig.Reset24h) content;
                save("Basic"); // some units do not answer the whitelist extract
                int firmware = Integer.parseInt(String.valueOf(identification.firmware).substring(0, 1));
                if (firmware > 7 || firmware < 2) {
                    log("6. getting COM port configuration");
                    return request(InosatConfig.OUT_GET_COM_PORT);
                }
                log("6. COM port configuration skipped for firmware " + firmware + ", getting RFID whitelist");
                return request(InosatConfig.OUT_WHITELIST_EXTRACT);
            case InosatConfig.TYPE_COM_PORT:
                comPort = (InosatConfig.ComPort) content;
                log("7. COM port configuration received, getting RFID whitelist");
                return request(InosatConfig.OUT_WHITELIST_EXTRACT);
            case InosatConfig.TYPE_WHITELIST_EXTRACT:
                InosatConfig.Whitelist whitelist = (InosatConfig.Whitelist) content;
                if (whitelist.rfids.length > 0) {
                    rfids.addAll(Arrays.asList(whitelist.rfids));
                    if (whitelist.remain > InosatConfig.WHITELIST_BATCH) {
                        return null; // more answers follow
                    }
                }
                log("7. RFIDs received: " + rfids);
                save("Basic+RFIDs"); // not all units have an Xpert
                log("8. getting Xpert vehicle configuration");
                return xpert(InosatConfig.XPERT_GET_VEHICLE);
            case InosatConfig.TYPE_XPERT_COMMAND:
                InosatConfig.XpertResponse response = (InosatConfig.XpertResponse) content;
                switch (response.command) {
                    case InosatConfig.XPERT_GET_VEHICLE:
                        vehicle = (InosatConfig.Vehicle) response.content;
                        log("9. Xpert vehicle configuration received, getting Xpert firmware");
                        return xpert(InosatConfig.XPERT_GET_FIRMWARE);
                    case InosatConfig.XPERT_GET_FIRMWARE:
                        xpertFirmware = (String) response.content;
                        log("10. Xpert firmware " + xpertFirmware + " received, all done");
                        save("Basic+RFIDs+Xpert");
                        return null;
                    default:
                        log("unexpected Xpert answer " + response.command);
                        return null;
                }
            default:
                if (LOCATION_TYPES.contains(type)) {
                    if (imei == null || imei.isEmpty()) {
                        imei = InosatConfig.imei(message);
                    }
                    if (version == 0) {
                        version = message[0] & 0xFF;
                    }
                    log("1. location received, getting general configuration");
                    return request(InosatConfig.OUT_GET_CONFIGURATION);
                }
                log("not a configuration message, type " + type);
                return null;
        }
    }

    private byte[] openRequest(int type) {
        return InosatOpenConfig.frame(InosatOpenConfig.request(type));
    }

    private byte[] handleOpen(byte[] message) throws Exception {
        Object content;
        try {
            content = InosatOpenConfig.decode(message);
        } catch (RuntimeException e) {
            log("undecoded: " + e.getMessage());
            return null;
        }
        int type = message[9] & 0xFF;
        switch (type) {
            case InosatOpenConfig.TYPE_UNIT_IDENTIFICATION:
                openIdentification = (InosatOpenConfig.Identification) content;
                imei = openIdentification.imei;
                log("0. identification received, getting location");
                return openRequest(InosatOpenConfig.OUT_GET_LOCATION);
            case InosatOpenConfig.TYPE_UNIT_CONFIGURATION:
                openGeneral = (InosatOpenConfig.General) content;
                log("2. unit configuration received, getting GPRS configuration");
                return openRequest(InosatOpenConfig.OUT_GET_GPRS_CONFIGURATION);
            case InosatOpenConfig.TYPE_GPRS_CONFIGURATION:
                openGprs = (InosatOpenConfig.Gprs) content;
                save("Open Basic");
                log("3. GPRS configuration received, getting vehicle and driving configuration");
                return openRequest(InosatOpenConfig.OUT_GET_VEHICLE_AND_DRIVING);
            case InosatOpenConfig.TYPE_VEHICLE_AND_DRIVING:
                // the ConfigSaver logged it without saving it; saved now so the table has what the unit has
                openVehicle = (InosatOpenConfig.Vehicle) content;
                log("4. vehicle and driving configuration received, all done");
                save("Open Basic+Vehicle");
                return null;
            default:
                if (OPEN_LOCATION_TYPES.contains(type)) {
                    log("1. location received, getting unit configuration");
                    return openRequest(InosatOpenConfig.OUT_GET_UNIT_CONFIGURATION);
                }
                log("not a configuration message, type " + type);
                return null;
        }
    }

    /** Units with firmware 3.x, 4.x and 5.x before 52030 may not answer the driving configuration request. */
    static boolean hasDrivingConfiguration(int firmware) {
        switch (String.valueOf(firmware).charAt(0)) {
            case '3':
            case '4':
                return false;
            case '5':
                return firmware >= 52030;
            default:
                return true;
        }
    }

    /** bo_device_details.unittypeid of a protocol version. */
    static int unitType(int version) {
        switch (version) {
            case 5:
                return 5;
            case 6:
                return 7;
            case InosatConfig.V41:
                return 8;
            case InosatConfig.V42:
                return 11;
            default:
                return 12;
        }
    }

    /**
     * HH:MM:00 as the ConfigSaver wrote it. MySQL stored an invalid time (units without a reset send 255:255) as
     * 00:00:00; written directly here, the JDBC driver could refuse it.
     */
    static String resetTime(int hours, int minutes) {
        if (minutes > 59 || hours > 838) {
            return "00:00:00";
        }
        return String.format("%02d:%02d:00", hours, minutes);
    }

    private void save(String step) throws Exception {
        if (deviceId < 0) {
            deviceId = storage.deviceId(imei);
        }
        storage.save(fields());
        saved = step;
        log("saved " + step + " for device " + deviceId);
    }

    private static int bool(boolean value) {
        return value ? 1 : 0;
    }

    /** bo_device_details columns, as ConfigurationSaver.SaveConfInDB wrote them. */
    Map<String, Object> fields() {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("lastactiondate", NOW);
        f.put("lastaction", "Configuration Received");
        f.put("deviceid", deviceId);
        f.put("LastSavedConfig", NOW);
        f.put("ReadFromUnit", 1);
        f.put("unittypeid", unitType(version));
        f.put("inroaming", bool(roaming));

        if (identification != null) {
            f.put("gpsmanuf", identification.gpsManufacturer);
            f.put("gpsmodel", identification.gpsModel);
            f.put("gpsmdesc", identification.gsmModelDesc);
            f.put("gsmrevision", identification.gsmRevision);
            f.put("mbversion", identification.motherBoardVersion);
        }
        if (openIdentification != null) {
            f.put("gpsmanuf", openIdentification.gpsManufacturer);
            f.put("gpsmodel", openIdentification.gpsModel);
            f.put("gpsmdesc", openIdentification.gsmModelDescription);
            f.put("gsmrevision", openIdentification.gsmRevision);
            f.put("mbversion", openIdentification.motherBoardVersion);
        }

        if (general != null) {
            InosatConfig.General c = general;
            f.put("RecordingPeriocidityNational", c.periodicity);
            f.put("RecordingPeriodRoaming", c.periodicityRoaming);
            f.put("MaxSpeed", c.maxSpeedAllowed);
            f.put("LocationsWithIgnitionOff", bool(!c.routeCompressed));
            for (int i = 1; i <= 5; i++) {
                InosatConfig.DigitalPort port = c.digitalPorts[i - 1];
                f.put("DigitalPort" + i + "Enabled", bool(port.autoStoreOnOnToOff || port.autoStoreOnOffToOn));
            }
            f.put("ImmobilizationType", c.immobilizationType & 0xFF);
            f.put("LowConsumptionTimeOut", c.lowConsumptionTimeout);
            f.put("RecordingPeriodSpeeding", c.periodicitySpeeding);
            f.put("SendingPeriodNational", c.periodicitySendGprs);
            f.put("SendingPeriodRoaming", c.periodicitySendGprsRoaming);
            f.put("GpsResetTimout", c.gpsResetTimeout);
            f.put("IgnitionType", c.ignitionType);
            f.put("ConfiguredPhoneNumber", c.unitPhoneNumber);
            f.put("bootloader", c.bootLoaderVersion);
            f.put("firmware", c.firmwareVersion);
        }

        if (gprs != null) {
            f.put("UDP", bool(gprs.allowUdp));
            f.put("GprsNational", bool(gprs.allowNational));
            f.put("Roaming", bool(gprs.allowRoaming));
            f.put("CloseSocketTimeout", gprs.recloseSocketTimeout);
            f.put("SocketAlwaysOpen", bool(!gprs.alwaysOpenedDisabled));
            f.put("ConfiguredGprsUser", gprs.userName);
            f.put("ConfiguredGprsPassword", gprs.userName); // as the ConfigSaver did: the password is not kept
            f.put("ConfiguredServerPortNumber", gprs.serverPortNumber);
        }

        if (extraGprs != null) {
            f.put("ConfiguredGprsAPN", extraGprs.accessPoint);
            f.put("ConfiguredServerAddress", extraGprs.serverAddress);
        }

        if (driving != null) {
            InosatConfig.Driving c = driving;
            if (c.v2) {
                f.put("StopNavigator", bool(c.navigatorDisabled));
                f.put("WakeupOnMovement", bool(c.accelerometerWakeUp));
                f.put("MobiagProfile", bool(c.mobiagProfile));
                f.put("HasTaximeter", bool(c.hasTaximeter));
                f.put("RotationSensorTimeout", c.rotationSensorTimeout);
                f.put("ConfigureAccelerometer", 0);
                f.put("AccelerometerFrontFace", c.accelerometerFrontFace);
                f.put("DriverKeyBuzzerFrequency", c.driverKeyBuzzerFrequency);
                f.put("SatelliteActivationTimeout", c.satelliteActivationTimeout);
                f.put("ImmobilizationDelay", c.immobilizationDelay);
                f.put("DistanceTravelled", bool(c.distanceTravelled));
            }
            f.put("AnalogPortProfile", c.analogConfiguration);
            f.put("VehicleType", c.vehicleType);
            f.put("IAmAliveTimer", c.aliveTimer);
            f.put("BrakeSensorTimer", c.brakeSensorTimer);
            f.put("PeripheralsPowerEnable", bool(c.peripheralsPowerEnable));
            f.put("HarshBrakingAlarm", bool(c.harshBrakingAlarm));
            f.put("HarshAccelerationAlarm", bool(c.harshAccelerationAlarm));
            f.put("DriverKeyBuzzerTimerON", c.timeOn);
            f.put("DriverKeyBuzzerTimerOFF", c.timeOff);
            f.put("DriverKeyBuzzerSpeedValue", c.speedLimitValue);
            f.put("HarshAccelerationLevel", c.harshAccelerationThreshold);
            f.put("HarshBrakeLevel", c.harshBrakingThreshold);
            f.put("HarshTurnLevel", c.harshCorneringThreshold);
            f.put("RotationSensorDetection", bool(c.concreteMixerDrumMode));
            f.put("TemperatureChangesStore", bool(c.temperatureChangesStore));
        }

        if (reset24h != null) {
            f.put("24hResetEnabled", bool(reset24h.resetEnabled));
            f.put("24hResetDayOfWeek", reset24h.dayOfWeek);
            f.put("24hResetTime", resetTime(reset24h.hours, reset24h.minutes));
        }

        if (comPort != null) {
            f.put("RS485PortFunction", comPort.rs485PortFunction);
            f.put("UartaPortFunction", comPort.uartaPortFunction);
            f.put("UartaSubFunction", comPort.uartaSubFunction);
            f.put("UartbPortFunction", comPort.uartbPortFunction);
            f.put("UartbSubFunction", comPort.uartbSubFunction);
        }

        f.put("ConfigureRfidMask", bool(!rfids.isEmpty()));
        f.put("RfidMaskEnable", bool(!rfids.isEmpty()));
        f.put("RfidMask", String.join(",", rfids));

        if (vehicle != null) {
            InosatConfig.Vehicle c = vehicle;
            f.put("CanBusEnabled", bool(c.canProtocolId > 0));
            f.put("CanProtocolId", c.canProtocolId);
            f.put("TachoProtocolId", c.tachoProtocolId);
            f.put("HasTachograph", bool(c.hasTachograph));
            f.put("HasThermoking", bool(c.hasThermoking));
            f.put("LowRpm", c.xpertLowRpm);
            f.put("HighRpm", c.xpertHighRpm);
            f.put("EcoLow", c.xpertLowRpmEco);
            f.put("EcoHigh", c.xpertHighRpmEco);
            f.put("HarshBrakeLevelXpert", c.harshBrakingThreshold);
            f.put("HarshAccelerationLevelXpert", c.harshAccelerationThreshold);
            f.put("HighTemperature", c.xpertHighEngTemperature);
        }

        if (xpertFirmware != null) {
            f.put("inoxpertfirmware", xpertFirmware);
        }

        if (openGeneral != null) {
            InosatOpenConfig.General c = openGeneral;
            f.put("DigitalPort1Enabled", bool(c.digitalPorts[0] == 3));
            f.put("RecordingPeriodSpeeding", c.routeRecordingOverspeedTimer);
            f.put("MaxSpeed", c.maximumSpeed);
            f.put("LowConsumptionTimeOut", c.lowPowerTimeout);
            f.put("HeadingChangesStore", bool(c.recordHeadingChangeEvents));
            f.put("LocationsWithIgnitionOff", bool(!c.routeCompression));
            f.put("GpsResetTimout", c.gpsResetTimeout);
            f.put("RecordingPeriocidityNational", c.routeRecordingNationalTimer);
            f.put("RecordingPeriodRoaming", c.routeRecordingRoamingTimer);
            f.put("SendingPeriodNational", c.gprsSendingNationalTimer);
            f.put("SendingPeriodRoaming", c.gprsSendingRoamingTimer);
            f.put("VehicleType", c.vehicleType);
            f.put("IgnitionType", c.ignitionType);
        }

        if (openGprs != null) {
            InosatOpenConfig.Gprs c = openGprs;
            f.put("ConfiguredServerPortNumber", c.serverPort);
            f.put("ConfiguredServerAddress", c.serverAddress);
            f.put("ConfiguredGprsAPN", c.accessPoint);
            f.put("ConfiguredGprsUser", c.userName);
            f.put("ConfiguredGprsPassword", c.userName); // as the ConfigSaver did: the password is not kept
            f.put("UDP", bool(c.allowUdp));
            f.put("GprsNational", bool(c.allowNational));
            f.put("Roaming", bool(c.allowRoaming));
        }

        if (openVehicle != null) {
            InosatOpenConfig.Vehicle c = openVehicle;
            f.put("CanBusEnabled", bool(c.canBusEnabled));
            f.put("CanProtocolId", c.vehicleId);
            f.put("TachoProtocolId", c.tachoProtocolId);
            f.put("HasTachograph", bool(c.hasTachograph));
            f.put("HasThermoking", bool(c.hasThermoking));
            f.put("LowRpm", c.lowRpm);
            f.put("HighRpm", c.highRpm);
            f.put("EcoLow", c.lowRpmEco);
            f.put("EcoHigh", c.highRpmEco);
            f.put("HarshBrakeLevelXpert", c.harshBrakingThreshold);
            f.put("HarshAccelerationLevelXpert", c.harshAccelerationThreshold);
            f.put("HighTemperature", c.highEngineTemperature);
        }
        return f;
    }

}
