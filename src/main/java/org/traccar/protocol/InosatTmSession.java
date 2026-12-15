package org.traccar.protocol;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.Map;

/**
 * One configuration of a unit, ported from the TMService (TMServer.cs): the configuration saved in bo_device_details
 * is sent to the unit step by step, each step when the unit answers the previous one, and the progress is written
 * to bo_device_details (lastaction, connectionlog) as before. Works for the 4.x protocol and for ICP units.
 * No network or database here: messages in, messages out, database through {@link Storage}.
 */
class InosatTmSession {

    private static final Logger LOGGER = LoggerFactory.getLogger(InosatTmSession.class);

    /** The lastaction texts the TMService wrote when the connection ended early (.NET messages). */
    static final String CLOSED = "connection closed by unit";
    static final String TIMED_OUT = "Unable to read data from the transport connection: Connection timed out.";
    static final String RESET = "Unable to read data from the transport connection: Connection reset by peer.";
    static final String NULL_REFERENCE = "Object reference not set to an instance of an object.";

    static final String DEFAULT_SERVER = "nlbgps.pinme.io";
    static final int DEFAULT_OPEN_PORT = 9095;

    static final String CONFIGURATION_QUERY = "SELECT d.phone, d.attributes->>'$.apn' apn, dd.* FROM tc_devices d"
            + " INNER JOIN bo_device_details dd ON d.id = dd.deviceid WHERE ";

    /** What the TMService saved as rawdatasent for ICP units: the default configuration, serialized before use. */
    static final String OPEN_RAW_DATA_SENT = "{\"VehicleType\":0,\"ImmobilizationType\":0,\"IgnitionType\":0,"
            + "\"UdpToTcp\":0,\"TcpToUdp\":0,\"LowPowerTimeout\":0,\"MaximumSpeed\":120,\"ImmobilizationSpeed\":0,"
            + "\"RouteRecordingNationalTimer\":60,\"RouteRecordingRoamingTimer\":60,\"RouteRecordingOverspeedTimer\":0,"
            + "\"GprsSendingNationalTimer\":60,\"GprsSendingRoamingTimer\":300,\"GpsResetTimeout\":3600,"
            + "\"RouteCompression\":true,\"RecordPowerSourChanEvents\":true,\"RecordEnclosureOpeningEvents\":true,"
            + "\"RecordHeadingChangeEvents\":true,\"RecordTemperatureChangeEvents\":false,"
            + "\"SpeedLimitBuzzerAlarm\":false,\"HarshBuzzerAlarm\":false,\"DigitalPort1\":0,\"DigitalPort2\":0,"
            + "\"DigitalPort3\":0,\"DigitalPort4\":0,\"DigitalPort5\":0,\"GprsReconnectTimeout\":1,"
            + "\"GprsReopenSocketTimeout\":1,\"GprsRecloseSockectTimeout\":10}"
            + "{\"AllowNational\":true,\"AllowRoaming\":false,\"AllowUdp\":false,\"ServerAddress\":\"gps.pinme.io\","
            + "\"ServerPortNumber\":9090,\"AccessPoint\":\"\",\"UserName\":\"\",\"Password\":\"\"}";

    interface Storage {
        /** Device id of the IMEI; throws when there is none. */
        long deviceId(String imei) throws Exception;

        /**
         * The device joined with its bo_device_details row (CONFIGURATION_QUERY), column names case insensitive and
         * TIME columns as text; null when there is no row.
         */
        Map<String, Object> configuration(long deviceId, boolean open) throws Exception;

        /** Sends the SMS that makes the unit connect to the configuration reader; false if it could not be sent. */
        boolean requestConfiguration(long deviceId);

        /** Runs an UPDATE of bo_device_details. */
        void update(String sql, Object... values) throws Exception;
    }

    /** The configuration was not found and the unit was sent to read it: nothing is written. */
    static final class NoConfigurationException extends Exception {
    }

    private final boolean open;
    private final Storage storage;

    private String imei = "";
    private long deviceId = -1;
    private int messageCount;
    private boolean done;

    // 4.x, with the defaults the TMService created when the unit connected
    private final InosatConfig.General general = new InosatConfig.General();
    private final InosatConfig.Gprs gprs = new InosatConfig.Gprs();
    private final InosatConfig.ExtraGprs extraGprs = new InosatConfig.ExtraGprs();
    private final InosatConfig.Driving driving = new InosatConfig.Driving();
    private final InosatConfig.Vehicle vehicle = new InosatConfig.Vehicle();
    private boolean canBusEnabled;
    private boolean sendAlternatorPoles;
    private final InosatConfig.Reset24h reset24h = new InosatConfig.Reset24h();
    private final InosatConfig.ComPort comPort = new InosatConfig.ComPort();
    private boolean sendComPort;
    private boolean whitelistErase;
    private String[] rfids = new String[0];
    private int batch;
    private int totalBatches;

    // ICP
    private final InosatOpenConfig.General openGeneral = new InosatOpenConfig.General();
    private final InosatOpenConfig.Gprs openGprs = new InosatOpenConfig.Gprs();
    private final InosatOpenConfig.Vehicle openVehicle = new InosatOpenConfig.Vehicle();

    InosatTmSession(boolean open, Storage storage) {
        this.open = open;
        this.storage = storage;
    }

    /** Finished, failed or sent to get its configuration first: the connection is to be closed. */
    boolean isDone() {
        return done;
    }

    String getImei() {
        return imei;
    }

    long getDeviceId() {
        return deviceId;
    }

    /** Handles one unescaped message from the unit; returns the framed answer, or null when there is none. */
    byte[] handle(byte[] message) {
        if (done) {
            return null;
        }
        try {
            Answer answer = open ? handleOpen(message) : handle4x(message);
            if (answer.finished) {
                finish();
            }
            return answer.data;
        } catch (NoConfigurationException e) {
            LOGGER.info("Config not found for:{} -> it will automatically get the config and try again", deviceId);
            done = true;
            return null;
        } catch (Exception e) {
            LOGGER.warn("Inosat configuration failed, deviceid: {} - imei: {}", deviceId, imei, e);
            fail(e instanceof NullPointerException ? NULL_REFERENCE : e.getMessage());
            return null;
        }
    }

    /** The connection ended (closed, timed out, reset) before the configuration finished. */
    void fail(String error) {
        if (done) {
            return;
        }
        done = true;
        if (deviceId < 0) {
            return;
        }
        try {
            storage.update("update bo_device_details set lastactiondate=now(), lastaction=? where deviceid=?",
                    error, deviceId);
        } catch (Exception e) {
            LOGGER.warn("Inosat configuration error not saved, deviceid: {}", deviceId, e);
        }
        LOGGER.warn("deviceid:{} - Error:{}", deviceId, error);
    }

    private void finish() throws Exception {
        done = true;
        if (deviceId < 0) {
            return;
        }
        storage.update("update bo_device_details set lastactiondate=now(), lastaction = 'Configuration OK',"
                + " connectionlog = concat(connectionlog, ';OK') where deviceid=?", deviceId);
        LOGGER.info("deviceid:{} - Finish imei:{}", deviceId, imei);
    }

    private static final class Answer {
        private final byte[] data;
        private final boolean finished;

        private Answer(byte[] data, boolean finished) {
            this.data = data;
            this.finished = finished;
        }
    }

    private static final Answer FINISHED = new Answer(null, true);

    private Answer send(byte[] message, String connectionLog) {
        if (connectionLog != null) {
            updateConnectionLog(connectionLog);
        }
        return new Answer(open ? InosatOpenConfig.frame(message) : InosatConfig.frame(message), false);
    }

    // ---------------------------------------------------------------- 4.x

    private Answer handle4x(byte[] message) throws Exception {
        int version = message[0] & 0xFF;
        int type = version >= 6 && version <= InosatConfig.V43 && message.length > 4 ? message[4] & 0xFF : -1;
        messageCount++;
        switch (type) {
            case InosatConfig.TYPE_IDENTIFICATION:
                InosatConfig.Identification identification = (InosatConfig.Identification) decode(message);
                imei = identification.gsmImei;
                deviceId = storage.deviceId(imei);
                LOGGER.info("deviceid:{} - Start imei:{}", deviceId, imei);
                initConfiguration(identification);
                unitConnected(new Object[] {
                    identification.bootloader, identification.firmware, identification.gpsManufacturer,
                    identification.gpsModel, identification.gsmModelDesc, identification.gsmRevision,
                    identification.motherBoardVersion}, (message[3] & 1) != 0, rawDataSent());
                cleanConnectionLog();
                return send(request(InosatConfig.OUT_GET_CONFIGURATION), "GeneralConfiguration");
            case InosatConfig.TYPE_GENERAL:
                if (messageCount == 2) {
                    return send(InosatConfig.encodeGeneral(InosatConfig.V43, general), "Configuration");
                }
                return send(InosatConfig.encodeGprs(InosatConfig.V43, gprs), "GprsConfiguration");
            case InosatConfig.TYPE_GPRS:
                return send(InosatConfig.encodeExtraGprs(InosatConfig.V43, extraGprs), "ExtraGprsConfiguration");
            case InosatConfig.TYPE_EXTRA_GPRS:
                return send(request(InosatConfig.OUT_GET_DRIVING_V2), "DrivingAndXpertConfiguration");
            case InosatConfig.TYPE_DRIVING_V2:
                if (messageCount == 6) {
                    return send(InosatConfig.encodeDriving(InosatConfig.V43, driving),
                            "DrivingAndXpertExtraGprsConfiguration");
                }
                if (reset24h.resetEnabled) {
                    return send(InosatConfig.encodeReset24h(InosatConfig.V43, reset24h), "Reset24HConfiguration");
                }
                return checkComPort(version);
            case InosatConfig.TYPE_RESET_24H:
                return checkComPort(version);
            case InosatConfig.TYPE_COM_PORT:
            case InosatConfig.TYPE_WHITELIST_INSERT:
            case InosatConfig.TYPE_WHITELIST_ERASE:
                return checkWhitelist(version);
            case InosatConfig.TYPE_WHITELIST_EXTRACT:
                return checkWhitelistExtract(InosatConfig.decodeWhitelist(version, message));
            case InosatConfig.TYPE_XPERT_COMMAND:
                if (!canBusEnabled) {
                    return FINISHED;
                }
                return handleXpert((InosatConfig.XpertResponse) decode(message));
            case InosatConfig.TYPE_IMPACT_SENSOR:
                return FINISHED;
            default:
                LOGGER.warn("this shouldn't happen, message: {}", type);
                return FINISHED;
        }
    }

    /** Decoded contents; where the C# decoder failed, the TMService failed on the missing contents. */
    private static Object decode(byte[] message) {
        try {
            Object content = InosatConfig.decode(message);
            if (content != null) {
                return content;
            }
        } catch (RuntimeException e) {
            LOGGER.info("undecoded message: {}", e.getMessage());
        }
        throw new IllegalStateException(NULL_REFERENCE);
    }

    private byte[] request(int type) {
        return InosatConfig.request(InosatConfig.V43, type);
    }

    private Answer checkComPort(int version) {
        if (sendComPort) {
            return send(InosatConfig.encodeComPort(InosatConfig.V43, comPort), "ComPortConfiguration");
        }
        return checkWhitelist(version);
    }

    private Answer checkWhitelist(int version) {
        if (whitelistErase) {
            whitelistErase = false;
            return send(InosatConfig.request(version, InosatConfig.OUT_WHITELIST_ERASE),
                    "SetDriverKey WhiteList Erase");
        }
        if (rfids.length == 0 || batch > totalBatches) {
            updateConnectionLog("SetDriverKey WhiteList Insert: finished or empty list");
            return checkXpert();
        }
        int from = (batch - 1) * InosatConfig.WHITELIST_BATCH;
        String[] ids = Arrays.copyOfRange(rfids, from, Math.min(rfids.length, batch * InosatConfig.WHITELIST_BATCH));
        Answer answer = send(InosatConfig.encodeWhitelistInsert(InosatConfig.V43, ids),
                "SetDriverKey WhiteList Insert, batch:" + batch + " from " + totalBatches);
        batch += 1;
        return answer;
    }

    private Answer checkWhitelistExtract(InosatConfig.Whitelist whitelist) throws Exception {
        if (whitelist.rfids.length > 0) {
            int remaining = whitelist.remain - InosatConfig.WHITELIST_BATCH;
            storage.update("update bo_device_details set  RfidMask = concat(RfidMask,?) where deviceid=?",
                    String.join(",", whitelist.rfids) + (remaining > 0 ? "," : ""), deviceId);
            updateConnectionLog("WhiteListExtract, still remaining: " + Math.max(remaining, 0) + " ids");
            if (remaining > 0) {
                return FINISHED;
            }
        }
        return checkXpert();
    }

    private Answer checkXpert() {
        if (canBusEnabled) {
            return send(InosatConfig.encodeVehicle(InosatConfig.V43, vehicle, InosatConfig.XPERT_GET_VEHICLE),
                    "CanBusConfiguration");
        }
        return FINISHED; // the impact sensor configuration is never sent
    }

    private Answer handleXpert(InosatConfig.XpertResponse response) throws Exception {
        switch (response.command) {
            case InosatConfig.XPERT_SET_VEHICLE:
                if (sendAlternatorPoles) {
                    return send(InosatConfig.encodeAlternatorPoles(InosatConfig.V43, vehicle.alternatorPoles),
                            "SetAlternatorPoleNumber");
                }
                return send(xpertFirmwareRequest(), "GetFirmwareVersion");
            case InosatConfig.XPERT_SET_ALTERNATOR_POLES:
                return send(xpertFirmwareRequest(), "GetFirmwareVersion");
            case InosatConfig.XPERT_GET_FIRMWARE:
                storage.update("UPDATE bo_device_details SET inoxpertfirmware=? WHERE deviceid = ?",
                        response.content, deviceId);
                return FINISHED;
            case InosatConfig.XPERT_GET_VEHICLE:
                return send(InosatConfig.encodeVehicle(InosatConfig.V43, vehicle), null);
            default:
                LOGGER.warn("Received unexpected XpertRemoteCommand response:{}", response.command);
                return FINISHED;
        }
    }

    private static byte[] xpertFirmwareRequest() {
        return InosatConfig.xpertCommand(InosatConfig.V43, InosatConfig.XPERT_GET_FIRMWARE, new byte[0]);
    }

    /** TMServer.InitConf: the configuration to send, from the device and its bo_device_details row. */
    private void initConfiguration(InosatConfig.Identification identification) throws Exception {
        Map<String, Object> r = configuration("d.id=");

        general.unitPhoneNumber = text(r.get("phone"));
        general.periodicity = unbox(r.get("RecordingPeriocidityNational"));
        general.periodicityRoaming = unbox(r.get("RecordingPeriodRoaming"));
        general.maxSpeedAllowed = unbox(r.get("MaxSpeed"));
        general.routeCompressed = !toBoolean(r.get("LocationsWithIgnitionOff"));
        general.storeRunningOnInternalBatteryChanges = toBoolean(r.get("StorePowerSupplyChanges"));
        for (int i = 0; i < 5; i++) {
            boolean enabled = toBoolean(r.get("DigitalPort" + (i + 1) + "Enabled"));
            general.digitalPorts[i].autoStoreOnOnToOff = enabled;
            general.digitalPorts[i].autoStoreOnOffToOn = enabled;
        }
        if (r.get("ImmobilizationType") != null) {
            general.immobilizationType = toByte(r.get("ImmobilizationType"));
        }
        general.lowConsumptionTimeout = unbox(r.get("LowConsumptionTimeOut"));
        general.periodicitySpeeding = unbox(r.get("RecordingPeriodSpeeding"));
        general.periodicitySendGprs = unbox(r.get("SendingPeriodNational"));
        general.periodicitySendGprsRoaming = unbox(r.get("SendingPeriodRoaming"));
        general.gpsResetTimeout = unbox(r.get("GpsResetTimout"));
        general.ignitionType = toByte(r.get("IgnitionType"));

        if (r.get("port") != null) {
            gprs.serverPortNumber = toInt32(r.get("port"));
        }
        gprs.allowUdp = toBoolean(r.get("UDP"));
        gprs.allowNational = toBoolean(r.get("GprsNational"));
        gprs.allowRoaming = toBoolean(r.get("Roaming"));
        gprs.recloseSocketTimeout = toByte(r.get("CloseSocketTimeout"));
        gprs.alwaysOpenedDisabled = !toBoolean(r.get("SocketAlwaysOpen"));

        if (r.get("apn") != null) {
            extraGprs.accessPoint = text(r.get("apn"));
        }
        extraGprs.serverAddress = r.get("server") != null ? text(r.get("server")) : DEFAULT_SERVER;

        InosatConfig.Driving d = driving;
        d.analogConfiguration = toByte(r.get("AnalogPortProfile"));
        d.vehicleType = r.get("VehicleType") == null ? 0 : unbox(r.get("VehicleType"));
        d.aliveLocationStore = true;
        d.aliveTimer = toByte(r.get("IAmAliveTimer"));
        d.navigatorDisabled = toBoolean(r.get("StopNavigator"));
        d.accelerometerWakeUp = toBoolean(r.get("WakeupOnMovement"));
        d.mobiagProfile = toBoolean(r.get("MobiagProfile"));
        d.hasTaximeter = toBoolean(r.get("HasTaximeter"));
        d.brakeSensorTimer = toByte(r.get("BrakeSensorTimer"));
        d.peripheralsPowerEnable = toBoolean(r.get("PeripheralsPowerEnable"));
        d.rotationSensorTimeout = toByte(r.get("RotationSensorTimeout"));
        if (toBoolean(r.get("ConfigureAccelerometer")) && r.get("AccelerometerFrontFace") != null) {
            d.accelerometerFrontFace = toByte(r.get("AccelerometerFrontFace"));
        }
        d.harshBrakingAlarm = toBoolean(r.get("HarshBrakingAlarm"));
        d.harshAccelerationAlarm = toBoolean(r.get("HarshAccelerationAlarm"));
        d.harshCorneringAlarm = toBoolean(r.get("HarshCorneringAlarm"));
        d.timeOn = toInt32(r.get("DriverKeyBuzzerTimerON"));
        d.timeOff = toInt32(r.get("DriverKeyBuzzerTimerOFF"));
        // as the TMService: the three flags follow the speed value
        d.speedingBuzzerAlarm = toBoolean(r.get("DriverKeyBuzzerSpeedValue"));
        d.speedLimitFilter = toBoolean(r.get("DriverKeyBuzzerSpeedValue"));
        d.speedLimitAlarm = toBoolean(r.get("DriverKeyBuzzerSpeedValue"));
        d.speedLimitValue = toInt32(r.get("DriverKeyBuzzerSpeedValue"));
        d.headingChangesStore = toBoolean(r.get("HeadingChangesStore"));
        d.driverKeyBuzzerFrequency = toInt32(r.get("DriverKeyBuzzerFrequency"));
        d.satelliteActivationTimeout = toInt32(r.get("SatelliteActivationTimeout"));
        d.immobilizationDelay = toInt32(r.get("ImmobilizationDelay"));
        d.harshAccelerationThreshold = toInt32(r.get("HarshAccelerationLevel"));
        d.harshBrakingThreshold = toInt32(r.get("HarshBrakeLevel"));
        d.harshCorneringThreshold = toInt32(r.get("HarshTurnLevel"));
        d.concreteMixerDrumMode = toBoolean(r.get("RotationSensorDetection"));
        d.temperatureChangesStore = toBoolean(r.get("TemperatureChangesStore"));
        d.distanceTravelled = toBoolean(r.get("DistanceTravelled"));
        if (toBoolean(r.get("RotationSensorDetection"))) {
            d.rotationProfile = 3;
        }

        InosatConfig.Vehicle v = vehicle;
        v.canProtocolId = toUInt16(r.get("CanProtocolId"));
        canBusEnabled = toBoolean(r.get("CanBusEnabled"));
        v.tachoProtocolId = toByte(r.get("TachoProtocolId"));
        v.hasTachograph = v.tachoProtocolId > 0;
        v.hasThermoking = toBoolean(r.get("HasThermoking"));
        v.xpertLowRpm = toUInt16(r.get("LowRpm"));
        v.xpertHighRpm = toUInt16(r.get("HighRpm"));
        v.xpertLowRpmEco = toUInt16(r.get("EcoLow"));
        v.xpertHighRpmEco = toUInt16(r.get("EcoHigh"));
        v.harshBrakingThreshold = toUInt16(r.get("HarshBrakeLevelXpert"));
        v.harshAccelerationThreshold = toUInt16(r.get("HarshAccelerationLevelXpert"));
        v.xpertHighEngTemperature = toUInt16(r.get("HighTemperature"));
        v.alternatorPoles = toInt32(r.get("AlternatorPoles"));
        sendAlternatorPoles = v.alternatorPoles > 0;

        reset24h.resetEnabled = toBoolean(r.get("24hresetenabled"));
        String[] time = text(r.get("24hresettime")).split(":", -1);
        reset24h.dayOfWeek = 127; // all week days
        reset24h.hours = Integer.parseInt(time[0].trim());
        reset24h.minutes = Integer.parseInt(time[1].trim());

        comPort.rs485PortFunction = toInt32(r.get("RS485PortFunction"));
        comPort.uartaPortFunction = toInt32(r.get("UartaPortFunction"));
        comPort.uartaSubFunction = toInt32(r.get("UartaSubFunction"));
        comPort.uartbPortFunction = toInt32(r.get("UartbPortFunction"));
        comPort.uartbSubFunction = toInt32(r.get("UartbSubFunction"));
        int firmware = Integer.parseInt(String.valueOf(identification.firmware).substring(0, 1));
        sendComPort = (firmware > 7 || firmware < 2)
                && (comPort.rs485PortFunction != 0 || comPort.uartaPortFunction != 0
                || comPort.uartaSubFunction != 0 || comPort.uartbPortFunction != 0
                || comPort.uartbSubFunction != 0);

        whitelistErase = true;
        rfids = Arrays.stream(text(r.get("RfidMask")).split(",")).filter(s -> !s.isEmpty()).toArray(String[]::new);
        totalBatches = (rfids.length + InosatConfig.WHITELIST_BATCH - 1) / InosatConfig.WHITELIST_BATCH;
        if (totalBatches > 0) {
            batch = 1;
        }
    }

    // ---------------------------------------------------------------- ICP

    private Answer handleOpen(byte[] message) throws Exception {
        int type = message.length > 9 ? message[9] & 0xFF : -1;
        switch (type) {
            case InosatOpenConfig.TYPE_UNIT_IDENTIFICATION:
                InosatOpenConfig.Identification identification = decodeOpenIdentification(message);
                imei = identification.imei;
                deviceId = storage.deviceId(imei);
                LOGGER.info("deviceid:{} - Open Start imei:{}", deviceId, imei);
                initOpenConfiguration();
                unitConnected(new Object[] {
                    identification.bootloader, identification.firmware, identification.gpsManufacturer,
                    identification.gpsModel, identification.gsmModelDescription, identification.gsmRevision,
                    identification.motherBoardVersion}, false, OPEN_RAW_DATA_SENT);
                return send(InosatOpenConfig.encodeGeneral(openGeneral), null);
            case InosatOpenConfig.TYPE_UNIT_CONFIGURATION:
                return send(InosatOpenConfig.encodeGprs(openGprs), null);
            case InosatOpenConfig.TYPE_GPRS_CONFIGURATION:
                if (!openVehicle.canBusEnabled) {
                    return FINISHED;
                }
                return send(InosatOpenConfig.encodeVehicle(openVehicle), null);
            case InosatOpenConfig.TYPE_VEHICLE_AND_DRIVING:
                return FINISHED;
            default:
                LOGGER.warn("this shouldn't happen, ICP message received:{}", type);
                return FINISHED;
        }
    }

    private static InosatOpenConfig.Identification decodeOpenIdentification(byte[] message) {
        try {
            Object content = InosatOpenConfig.decode(message);
            if (content instanceof InosatOpenConfig.Identification) {
                return (InosatOpenConfig.Identification) content;
            }
        } catch (RuntimeException e) {
            LOGGER.info("undecoded ICP message: {}", e.getMessage());
        }
        throw new IllegalStateException(NULL_REFERENCE);
    }

    /** TMServer.InitOpenConf. */
    private void initOpenConfiguration() throws Exception {
        Map<String, Object> r = configuration("deviceid=");

        InosatOpenConfig.General c = openGeneral;
        c.digitalPorts[0] = toBoolean(r.get("DigitalPort1Enabled")) ? 3 : 0;
        c.routeRecordingOverspeedTimer = unbox(r.get("RecordingPeriodSpeeding"));
        c.maximumSpeed = unbox(r.get("MaxSpeed"));
        c.lowPowerTimeout = unbox(r.get("LowConsumptionTimeout"));
        c.recordHeadingChangeEvents = toBoolean(r.get("HeadingChangesStore"));
        c.routeCompression = !toBoolean(r.get("LocationsWithIgnitionOff"));
        c.gpsResetTimeout = unbox(r.get("GpsResetTimout"));
        c.ignitionType = toByte(r.get("IgnitionType"));
        c.routeRecordingNationalTimer = unbox(r.get("RecordingPeriocidityNational"));
        c.routeRecordingRoamingTimer = unbox(r.get("RecordingPeriodRoaming"));
        c.gprsSendingNationalTimer = unbox(r.get("SendingPeriodNational"));
        c.gprsSendingRoamingTimer = unbox(r.get("SendingPeriodRoaming"));
        c.vehicleType = (r.get("VehicleType") == null ? 0 : unbox(r.get("VehicleType"))) & 0xFF;

        InosatOpenConfig.Gprs g = openGprs;
        g.serverPort = r.get("port") != null ? toInt32(r.get("port")) : DEFAULT_OPEN_PORT;
        if (r.get("apn") != null) {
            g.accessPoint = text(r.get("apn"));
        }
        g.serverAddress = r.get("server") != null ? text(r.get("server")) : DEFAULT_SERVER;
        g.allowUdp = toBoolean(r.get("UDP"));
        g.allowRoaming = toBoolean(r.get("Roaming"));
        g.allowNational = toBoolean(r.get("GprsNational"));

        InosatOpenConfig.Vehicle v = openVehicle;
        v.vehicleId = toUInt16(r.get("CanProtocolId"));
        v.canBusEnabled = toBoolean(r.get("CanBusEnabled"));
        v.tachoProtocolId = toByte(r.get("TachoProtocolId"));
        v.hasTachograph = v.tachoProtocolId > 0;
        v.hasThermoking = toBoolean(r.get("HasThermoking"));
        v.lowRpm = toUInt16(r.get("LowRpm"));
        v.highRpm = toUInt16(r.get("HighRpm"));
        v.lowRpmEco = toUInt16(r.get("EcoLow"));
        v.highRpmEco = toUInt16(r.get("EcoHigh"));
        v.harshBrakingThreshold = toUInt16(r.get("HarshBrakeLevelXpert"));
        v.harshAccelerationThreshold = toUInt16(r.get("HarshAccelerationLevelXpert"));
        v.highEngineTemperature = toUInt16(r.get("HighTemperature"));
    }

    // ---------------------------------------------------------------- database

    /** The row to configure; without one the unit is sent to the configuration reader first. */
    private Map<String, Object> configuration(String condition) throws Exception {
        Map<String, Object> r = storage.configuration(deviceId, open);
        if (r == null) {
            if (storage.requestConfiguration(deviceId)) {
                throw new NoConfigurationException();
            }
            throw new IllegalStateException("No configuration found -> try get config first "
                    + CONFIGURATION_QUERY + condition + deviceId);
        }
        return r;
    }

    /**
     * TMServer.UpdatePendingConf, identification: bootloader, firmware, GPS manufacturer, GPS model, GSM model
     * description, GSM revision, motherboard version. Errors are logged only.
     */
    private void unitConnected(Object[] identification, boolean roaming, String rawDataSent) {
        Object[] values = Arrays.copyOf(identification, identification.length + 3);
        values[identification.length] = roaming ? 1 : 0;
        values[identification.length + 1] = rawDataSent;
        values[identification.length + 2] = deviceId;
        try {
            storage.update("update bo_device_details set bootloader=?, firmware=?, gpsmanuf=?, gpsmodel=?,"
                    + " gpsmdesc=?, gsmrevision=?, mbversion=?, lastactiondate=now(), lastaction='Unit connected',"
                    + " inroaming=?, rawdatasent=? where deviceid=?", values);
        } catch (Exception e) {
            LOGGER.warn("{}, moving on...", deviceId, e);
        }
    }

    private void updateConnectionLog(String text) {
        try {
            storage.update("update bo_device_details set connectionlog = concat(connectionlog,?) where deviceid=?",
                    ";sent " + text, deviceId);
        } catch (Exception e) {
            LOGGER.warn("{},{}, moving on...", deviceId, text, e);
        }
    }

    private void cleanConnectionLog() {
        try {
            storage.update("update bo_device_details set connectionlog = now() where deviceid=?", deviceId);
        } catch (Exception e) {
            LOGGER.warn("{}, moving on...", deviceId, e);
        }
    }

    // ---------------------------------------------------------------- .NET conversions of the row values

    private static String text(Object value) {
        return value == null ? "" : value.toString();
    }

    /** C# (int) unboxing. */
    private static int unbox(Object value) {
        if (!(value instanceof Integer)) {
            throw new IllegalStateException("Specified cast is not valid.");
        }
        return (Integer) value;
    }

    /** Convert.ToBoolean. */
    private static boolean toBoolean(Object value) {
        if (value == null) {
            throw new IllegalStateException("Object cannot be cast from DBNull to other types.");
        }
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        if (value instanceof Number) {
            return ((Number) value).doubleValue() != 0;
        }
        String s = value.toString().trim();
        if (s.equalsIgnoreCase("true")) {
            return true;
        }
        if (s.equalsIgnoreCase("false")) {
            return false;
        }
        throw new IllegalStateException("String '" + value + "' was not recognized as a valid Boolean.");
    }

    private static long toLong(Object value) {
        if (value == null) {
            throw new IllegalStateException("Object cannot be cast from DBNull to other types.");
        }
        if (value instanceof Boolean) {
            return (Boolean) value ? 1 : 0;
        }
        if (value instanceof Number) {
            return Math.round(((Number) value).doubleValue());
        }
        return Long.parseLong(value.toString().trim());
    }

    /** Convert.ToInt32. */
    private static int toInt32(Object value) {
        long result = toLong(value);
        if (result < Integer.MIN_VALUE || result > Integer.MAX_VALUE) {
            throw new IllegalStateException("Value was either too large or too small for an Int32.");
        }
        return (int) result;
    }

    /** Convert.ToByte. */
    private static int toByte(Object value) {
        long result = toLong(value);
        if (result < 0 || result > 0xFF) {
            throw new IllegalStateException("Value was either too large or too small for an unsigned byte.");
        }
        return (int) result;
    }

    /** Convert.ToUInt16. */
    private static int toUInt16(Object value) {
        long result = toLong(value);
        if (result < 0 || result > 0xFFFF) {
            throw new IllegalStateException("Value was either too large or too small for a UInt16.");
        }
        return (int) result;
    }

    // ---------------------------------------------------------------- rawdatasent

    /** The configuration objects as the TMService serialized them (Newtonsoft.Json, its property order). */
    private String rawDataSent() {
        Json j = new Json();
        InosatConfig.General c = general;
        j.begin()
                .add("AnswerUnidentifiedVoicePhoneNumber", c.answerUnidentifiedVoicePhoneNumber)
                .add("AnswerDifferentVoicePhoneNumber", c.answerDifferentVoicePhoneNumber)
                .add("VoiceRingingVolume", c.voiceRingingVolume)
                .add("AllowRoamingVoice", c.allowRoamingVoice)
                .add("AnswerRoamingVoice", c.answerRoamingVoice)
                .add("PeriodicityRoaming", c.periodicityRoaming)
                .add("PeriodicitySendGPRS", c.periodicitySendGprs)
                .add("PeriodicitySendGPRSRoaming", c.periodicitySendGprsRoaming)
                .add("GPSResetTimeout", c.gpsResetTimeout)
                .add("ConnectionString", c.connectionString)
                .add("GPRSUDPtoTCPTimeout", c.gprsUdpToTcpTimeout)
                .add("GPRSTCPtoUDPTimeout", c.gprsTcpToUdpTimeout)
                .add("AutoSendOnRunningOnInternalBattery", c.autoSendOnRunningOnInternalBattery)
                .add("StoreRunningOnInternalBatteryChanges", c.storeRunningOnInternalBatteryChanges)
                .add("AutoSendOnDisconnectedGpsAntenna", c.autoSendOnDisconnectedGpsAntenna)
                .add("StoreDisconnectedGpsAntennaChanges", c.storeDisconnectedGpsAntennaChanges)
                .add("NetworkId", c.networkId)
                .add("ImmobilizationType", c.immobilizationType)
                .add("IgnitionType", c.ignitionType)
                .add("AutoRouteExtractionLimit", 0)
                .add("ShutdownVoltage", c.shutdownVoltage)
                .add("LowConsumptionTimeOut", c.lowConsumptionTimeout)
                .add("ImmobilizationSpeed", c.immobilizationSpeed)
                .add("PeriodicitySpeeding", c.periodicitySpeeding)
                .add("AllowRoamingData", c.allowRoamingData)
                .add("AllowSmsOnRoaming", c.allowSmsOnRoaming)
                .add("AutoSendOnSimChange", c.autoSendOnSimChange)
                .add("AutoSendOnShutdown", c.autoSendOnShutdown)
                .add("AutoSendOnSpeeding", c.autoSendOnSpeeding)
                .add("AutoSendOnImmobilized", c.autoSendOnImmobilized)
                .add("FirmwareVersion", c.firmwareVersion)
                .add("BootLoaderVersion", c.bootLoaderVersion)
                .add("SimCardSlot", c.simCardSlot)
                .add("ProtocolVersion", 0)
                .add("UnitPhoneNumber", c.unitPhoneNumber)
                .add("AutoSendOnIgnition", c.autoSendOnIgnition)
                .add("ClientNumber", c.clientNumber)
                .add("CommDevicePhoneNumber", c.commDevicePhoneNumber)
                .add("MaxSpeedAllowed", c.maxSpeedAllowed)
                .add("IgnitionOffTurnsGpsOff", false)
                .add("AnswerRoamingData", c.answerRoamingData)
                .add("IsRouteCompressed", c.routeCompressed)
                .add("AutoSendOnFirstLocation", c.autoSendOnFirstLocation)
                .add("Periodicity", c.periodicity)
                .add("SendPeriodicityNationalDay", 60)
                .add("SendPeriodicityNationalNight", 60)
                .add("SendPeriodicityRoamingDay", 60)
                .add("SendPeriodicityRoamingNight", 60);
        j.key("DigitalPorts").raw("[");
        for (int i = 0; i < c.digitalPorts.length; i++) {
            InosatConfig.DigitalPort port = c.digitalPorts[i];
            j.raw(i > 0 ? "," : "").begin()
                    .add("IsTypeInput", port.typeInput)
                    .add("AutoStoreOnOffToOn", port.autoStoreOnOffToOn)
                    .add("AutoStoreOnOnToOff", port.autoStoreOnOnToOff)
                    .add("AutoSendOnOffToOn", port.autoSendOnOffToOn)
                    .add("AutoSendOnOnToOff", port.autoSendOnOnToOff)
                    .add("IsVoiceAnswerButton", port.voiceAnswerButton)
                    .end();
        }
        j.raw("]");
        j.key("DigitalPortVariationSendsMessage").raw("[");
        for (int i = 0; i < c.digitalPorts.length; i++) {
            j.raw(i > 0 ? ",false" : "false");
        }
        j.raw("]")
                .add("RoamingNightStartsAt", "0001-01-01T00:00:00")
                .add("RoamingDayStartsAt", "0001-01-01T00:00:00")
                .add("NationalDayStartsAt", "0001-01-01T00:00:00")
                .add("NationalNightStartsAt", "0001-01-01T00:00:00")
                .end();

        InosatConfig.Gprs g = gprs;
        j.begin()
                .add("AllowUDP", g.allowUdp)
                .add("AlwaysOpenedDisabled", g.alwaysOpenedDisabled)
                .add("RecloseSocketTimeout", g.recloseSocketTimeout)
                .add("SimCardSlot", g.simCardSlot)
                .add("NetworkID", g.networkId)
                .add("UsePackRoaming", g.usePackRoaming)
                .add("PlainIPAddress", (String) null)
                .add("ConnectionString", "*99#")
                .add("AllowRoaming", g.allowRoaming)
                .add("AllowNational", g.allowNational)
                .add("ServerPortNumber", g.serverPortNumber)
                .add("UserName", g.userName)
                .add("Password", g.password)
                .add("AccessPoint", "")
                .add("ReconnectTimeout", g.reconnectTimeout)
                .add("ResendTimeout", g.resendTimeout)
                .add("ReopenSocketTimeout", g.reopenSocketTimeout)
                .end();

        InosatConfig.ExtraGprs e = extraGprs;
        j.begin()
                .add("ServerAddress", e.serverAddress)
                .add("AccessPoint", e.accessPoint)
                .add("SimCardSlot", e.simCardSlot)
                .add("NetworkID", e.networkId)
                .end();

        InosatConfig.Driving d = driving;
        j.begin()
                .add("RotationProfile", d.rotationProfile)
                .add("DistanceTravelled", d.distanceTravelled)
                .add("RotationSensorTimeout", d.rotationSensorTimeout)
                .add("FuelSamples", d.fuelSamples)
                .add("Input1", d.input1)
                .add("Input2", d.input2)
                .add("OutPut", d.output)
                .add("Timeout", d.timeout)
                .add("SatelliteActivationTimeout", d.satelliteActivationTimeout)
                .add("IgnitionEnable", d.ignitionEnable)
                .add("Sunday", d.sunday)
                .add("Monday", d.monday)
                .add("Tuesday", d.tuesday)
                .add("Wednesday", d.wednesday)
                .add("Thursday", d.thursday)
                .add("Friday", d.friday)
                .add("Saturday", d.saturday)
                .add("Hours", d.hours)
                .add("Minutes", d.minutes)
                .add("MaxDistance", d.maxDistance)
                .add("AccelerometerFrontFace", d.accelerometerFrontFace)
                .add("TurnAxis", d.turnAxis)
                .add("AccelAxis", d.accelAxis)
                .add("BrakeAxis", d.brakeAxis)
                .add("XOffset", d.xOffset)
                .add("YOffset", d.yOffset)
                .add("ZOffset", d.zOffset)
                .add("NavigatorDisabled", d.navigatorDisabled)
                .add("AccelerometerWakeUp", d.accelerometerWakeUp)
                .add("MobiagProfile", d.mobiagProfile)
                .add("HasTaximeter", d.hasTaximeter)
                .add("DriverKeyBuzzerFrequency", d.driverKeyBuzzerFrequency)
                .add("ImmobilizationDelay", d.immobilizationDelay)
                .add("HarshBrakingThreshold", d.harshBrakingThreshold)
                .add("HarshAccelerationThreshold", d.harshAccelerationThreshold)
                .add("HarshCorneringThreshold", d.harshCorneringThreshold)
                .add("XpertHighRPMEco", d.xpertHighRpmEco)
                .add("XpertLowRPMEco", d.xpertLowRpmEco)
                .add("XpertHighRPM", d.xpertHighRpm)
                .add("XpertLowRPM", d.xpertLowRpm)
                .add("XpertHighEngTemperature", d.xpertHighEngTemperature)
                .add("XpertFMSHarshBrakeThreshold", d.xpertFmsHarshBrakeThreshold)
                .add("XpertFMSHarshAccelerationThreshold", d.xpertFmsHarshAccelerationThreshold)
                .add("PDOPFilterThreshold", d.pdopFilterThreshold)
                .add("HDOPFilterThreshold", d.hdopFilterThreshold)
                .add("VDOPFilterThreshold", d.vdopFilterThreshold)
                .add("XpertFirmwareVersion", d.xpertFirmwareVersion)
                .add("TimeON", d.timeOn)
                .add("TimeOFF", d.timeOff)
                .add("SpeedLimitValue", d.speedLimitValue)
                .add("AliveTimer", d.aliveTimer)
                .add("WakeUpTimer", d.wakeUpTimer)
                .add("BrakeSensorTimer", d.brakeSensorTimer)
                .add("AnalogConfiguration", d.analogConfiguration)
                .add("EnclosureOpenedStore", d.enclosureOpenedStore)
                .add("EnclosureOpenedSMS", d.enclosureOpenedSms)
                .add("AliveLocationStore", d.aliveLocationStore)
                .add("HeadingChangesStore", d.headingChangesStore)
                .add("TemperatureChangesStore", d.temperatureChangesStore)
                .add("SpeedingFilter", d.speedingFilter)
                .add("HeadingFilter", d.headingFilter)
                .add("SpeedLimitFilter", d.speedLimitFilter)
                .add("PeripheralsPowerEnable", d.peripheralsPowerEnable)
                .add("HarshBrakingAlarm", d.harshBrakingAlarm)
                .add("HarshAccelerationAlarm", d.harshAccelerationAlarm)
                .add("HarshCorneringAlarm", d.harshCorneringAlarm)
                .add("SpeedLimitAlarm", d.speedLimitAlarm)
                .add("ConcreteMixerDrumMode", d.concreteMixerDrumMode)
                .add("NavigatorFw1750", d.navigatorFw1750)
                .add("SpeedingBuzzerAlarm", d.speedingBuzzerAlarm)
                .add("VehicleType", d.vehicleType)
                .end();

        InosatConfig.Vehicle v = vehicle;
        j.begin()
                .add("hasTachograph", v.hasTachograph)
                .add("hasThermoking", v.hasThermoking)
                .add("CanProtocolId", v.canProtocolId)
                .add("XpertLowRPM", v.xpertLowRpm)
                .add("XpertHighRPM", v.xpertHighRpm)
                .add("XpertLowRPMEco", v.xpertLowRpmEco)
                .add("XpertHighRPMEco", v.xpertHighRpmEco)
                .add("HarshBrakingThreshold", v.harshBrakingThreshold)
                .add("XpertHighEngTemperature", v.xpertHighEngTemperature)
                .add("HarshAccelerationThreshold", v.harshAccelerationThreshold)
                .add("tachoprotocolId", v.tachoProtocolId)
                .add("CanBusEnabled", canBusEnabled)
                .add("SendAlternatorPoles", sendAlternatorPoles)
                .add("AlternatorPoles", v.alternatorPoles)
                .end();
        return j.toString();
    }

    /** Just enough of Newtonsoft.Json's output: objects written one after the other. */
    static final class Json {
        private final StringBuilder out = new StringBuilder();
        private boolean first;

        Json begin() {
            out.append('{');
            first = true;
            return this;
        }

        Json end() {
            out.append('}');
            first = false;
            return this;
        }

        Json key(String name) {
            out.append(first ? "" : ",").append('"').append(name).append("\":");
            first = false;
            return this;
        }

        Json raw(String value) {
            out.append(value);
            return this;
        }

        Json add(String name, boolean value) {
            return key(name).raw(String.valueOf(value));
        }

        Json add(String name, int value) {
            return key(name).raw(String.valueOf(value));
        }

        /** Floats as Newtonsoft writes them: always with a decimal point. */
        Json add(String name, float value) {
            String text = Float.toString(value);
            if (value == Math.rint(value) && !Float.isInfinite(value) && Math.abs(value) < 1e7) {
                text = (long) value + ".0";
            }
            return key(name).raw(text);
        }

        Json add(String name, String value) {
            key(name);
            if (value == null) {
                return raw("null");
            }
            out.append('"');
            for (char ch : value.toCharArray()) {
                switch (ch) {
                    case '"':
                        out.append("\\\"");
                        break;
                    case '\\':
                        out.append("\\\\");
                        break;
                    case '\n':
                        out.append("\\n");
                        break;
                    case '\r':
                        out.append("\\r");
                        break;
                    case '\t':
                        out.append("\\t");
                        break;
                    case '\b':
                        out.append("\\b");
                        break;
                    case '\f':
                        out.append("\\f");
                        break;
                    default:
                        if (ch < 0x20) {
                            out.append(String.format("\\u%04x", (int) ch));
                        } else {
                            out.append(ch);
                        }
                        break;
                }
            }
            out.append('"');
            return this;
        }

        @Override
        public String toString() {
            return out.toString();
        }
    }

}
