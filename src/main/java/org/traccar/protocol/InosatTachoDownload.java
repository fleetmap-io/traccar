package org.traccar.protocol;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * One connection to the tachograph server, port of the TachoServer TachoDownload.Run (remote download) and of
 * InstallationValidator.Validate (installation check). It reads the unit as the C# did, 1024 bytes at most per
 * read, so the same messages are taken from the same reads. No network or database code: see {@link Unit},
 * {@link CardReader} and {@link Storage}.
 */
public class InosatTachoDownload {

    private static final Logger LOGGER = LoggerFactory.getLogger(InosatTachoDownload.class);

    public static final String VEHICLE = "V";
    public static final String DRIVER = "D";

    /** tacho_remotedownload status. */
    public static final int PENDING = 0;
    public static final int PROCESSING = 1;
    public static final int DONE = 2;

    /** tacho_remotedownload_details status. */
    public static final int START_REQUEST_SENT = 1;
    public static final int UNIT_CONNECTED = 2;
    public static final int ON_AUTHENTICATION = 3;
    public static final int DOWNLOADING_FILES = 4;
    public static final int FINISHED = 5;
    public static final int ERROR = 6;

    static final int UNIT_CONNECTION_TIMEOUT = 50_000;
    static final int DRIVER_CONNECTION_TIMEOUT = 600_000;

    /** Far above the real ones (about 1 KB and 150 KB), so that a bad peer cannot fill the memory. */
    static final int MAX_MESSAGE_SIZE = 64 * 1024;
    static final int MAX_FILE_SIZE = 16 * 1024 * 1024;

    private static final int UNIT_DATA_SIZE = 1024;
    private static final int VERSION_ICP = 10;

    private static final int STATUS_INIT = 0;
    private static final int STATUS_AUTH = 1;
    private static final int STATUS_REQUEST_REMDOWNLOAD = 2;
    private static final int STATUS_REMDOWNLOAD = 3;
    private static final int STATUS_CLOSED = 4;

    /** The connection to the unit, as a .NET NetworkStream: read returns 0 when it is closed. */
    public interface Unit {
        int read(byte[] buffer) throws IOException;

        /** Milliseconds, 0 = no timeout. */
        void setReadTimeout(int timeout);

        void write(byte[] bytes) throws IOException;
    }

    /** The card reader server (TachoClient). */
    public interface CardReader {
        String lock(String icc) throws Exception;

        byte[] getAtr(String sessionId) throws Exception;

        byte[] apdu(String sessionId, byte[] apdu) throws Exception;

        void unlock(String sessionId) throws Exception;
    }

    /** A tacho_remotedownload row. */
    public static class Request {
        private int parentId;
        private String type = "";
        private int companyId;
        private int entityId;
        private LocalDateTime start;
        private LocalDateTime end;
        private boolean overview;
        private boolean activities;
        private boolean eventsAndFaults;
        private boolean detailedSpeed;
        private boolean technicalData;
        private boolean cardDownload;

        @SuppressWarnings("checkstyle:ParameterNumber")
        public Request(int parentId, String type, int companyId, int entityId, LocalDateTime start,
                LocalDateTime end, boolean[] files) {
            this.parentId = parentId;
            this.type = type;
            this.companyId = companyId;
            this.entityId = entityId;
            this.start = start;
            this.end = end;
            overview = files[0];
            activities = files[1];
            eventsAndFaults = files[2];
            detailedSpeed = files[3];
            technicalData = files[4];
            cardDownload = files[5];
        }

        public String getType() {
            return type;
        }

        public LocalDateTime getStart() {
            return start;
        }

        public LocalDateTime getEnd() {
            return end;
        }

        public boolean isActivities() {
            return activities;
        }

        public boolean isEventsAndFaults() {
            return eventsAndFaults;
        }

        public boolean isDetailedSpeed() {
            return detailedSpeed;
        }

        public boolean isTechnicalData() {
            return technicalData;
        }

        int trep() {
            return InosatTachoMessage.trep(
                    overview, activities, eventsAndFaults, detailedSpeed, technicalData, cardDownload);
        }

        int lastTrep() {
            int last = 0;
            if (overview) {
                last = 1;
            }
            if (activities) {
                last = 2;
            }
            if (eventsAndFaults) {
                last = 3;
            }
            if (detailedSpeed) {
                last = 4;
            }
            if (technicalData) {
                last = 5;
            }
            if (cardDownload) {
                last = 6;
            }
            return last;
        }
    }

    /** CardDetails, read from the card answer. */
    public static class CardDetails {
        private final String number;
        private final String expiryDate;
        private final String company;
        private final String country;

        CardDetails(String number, String expiryDate, String company, String country) {
            this.number = number;
            this.expiryDate = expiryDate;
            this.company = company;
            this.country = country;
        }

        public String getNumber() {
            return number;
        }

        public String getExpiryDate() {
            return expiryDate;
        }

        public String getCompany() {
            return company;
        }

        public String getCountry() {
            return country;
        }
    }

    /** The database and S3 calls of the C# (TachoDownloadHelper and the inline queries). */
    public interface Storage {
        /** getId: the pending download of this temporary id, or 0. */
        int detailsId(int tempId) throws Exception;

        /** getRequestData: null when there is no row. */
        Request request(int detailsId) throws Exception;

        /** getEntityIdentifier: license plate or driver unique id, or the entity id. */
        String entityIdentifier(String type, int entityId) throws Exception;

        /** ChangeStatusDetails. */
        void changeStatusDetails(int id, int status, String text) throws Exception;

        /** ChangeStatusDetailsFinal. */
        @SuppressWarnings("checkstyle:ParameterNumber")
        void changeStatusDetailsFinal(int id, int parentId, String s3id, int status, int parentStatus,
                String result, InosatTachoMessage message, int lastSw1, int lastSw2) throws Exception;

        /** GetIccList. */
        List<String> iccList(int companyId) throws Exception;

        /** UPDATE tacho_remotedownload_details SET icc, sessionid. */
        void session(int id, String icc, String sessionId) throws Exception;

        /** INSERT INTO tacho_remotedownload_details_apdu. */
        void apdu(int id, String apdu, String response) throws Exception;

        /** UpdateTachoInstallation, only when the valid flag changes. */
        void updateInstallation(int deviceId, boolean valid) throws Exception;

        /** InstallationValidator.getDeviceId: the installation being checked, or -1. */
        int installationDeviceId(int tempId) throws Exception;

        /** InstallationValidator: UPDATE tacho_installation SET status = 2. */
        void installationResult(int deviceId, boolean valid, String result) throws Exception;

        /** PutObject: the S3 address of the file. */
        String putObject(String folder, String fileName, byte[] content) throws Exception;

        /** CALL tacho_last_download and the card details. */
        void downloaded(String icc, CardDetails cardDetails) throws Exception;
    }

    private final Unit unit;
    private final CardReader cardReader;
    private final Storage storage;

    private final long started = System.currentTimeMillis();
    private int count;
    private String lastSent;

    private int id;
    private int tempIdFromUnit;
    private int firmwareVersion;
    private int unitProtocolVersion = 9;
    private boolean icp;
    private Request request = new Request(0, "", 0, 0,
            LocalDateTime.of(1, 1, 1, 0, 0), LocalDateTime.of(1, 1, 1, 0, 0), new boolean[6]);
    private String entityIdentifier = "";
    private String s3id = "";
    private String icc;
    private String sessionId;
    private byte[] unitData;
    private int unitBytes;
    private byte[] lastMessageSent;
    private boolean sessionOpened;
    private boolean wrongMessage;
    private CardDetails cardDetails;
    private int lastSw1;
    private int lastSw2;
    private String errorMessage;
    private int serverStatus = STATUS_INIT;
    private int currentTrep;
    private final ByteArrayOutputStream fileVehicle = new ByteArrayOutputStream();
    private final ByteArrayOutputStream fileCard = new ByteArrayOutputStream();

    public InosatTachoDownload(Unit unit, CardReader cardReader, Storage storage) {
        this.unit = unit;
        this.cardReader = cardReader;
        this.storage = storage;
    }

    public int getId() {
        return id;
    }

    public int getTempId() {
        return tempIdFromUnit;
    }

    private String logId() {
        return id > 0 ? "[" + id + "] - " : "";
    }

    /** Run, without closing the connection. */
    public void run() {
        try {
            receiveFirstFromUnit();
            if (unitBytes <= 0) {
                return; // health check
            }
            readTempId();
            LOGGER.info("{}#TempID From Unit:{}", logId(), tempIdFromUnit);
            if (tempIdFromUnit <= 0) {
                LOGGER.warn("{}Bad tempID:{}", logId(), tempIdFromUnit);
                return;
            }
            id = storage.detailsId(tempIdFromUnit);
            LOGGER.info("{}#id: {} #unitProtocolVersion:{} #firmwareVersion:{}",
                    logId(), id, unitProtocolVersion, firmwareVersion);
            if (id <= 0) {
                if (validateInstallation()) {
                    return;
                }
                LOGGER.warn("{}Bad id:{}", logId(), id);
                return;
            }
            processDownload();
        } catch (Exception e) {
            LOGGER.error("{}General error:{}", logId(), message(e), e);
        }
    }

    private void receiveFirstFromUnit() throws IOException {
        count++;
        unitData = new byte[UNIT_DATA_SIZE];
        unitBytes = unit.read(unitData);
    }

    /** getTempIdFromUnit and getTempIdFromUnitICP, on the whole read buffer as in the C#. */
    private void readTempId() {
        try {
            if ((unitData[0] & 0xFF) == 0x0F && (unitData[1] & 0xFF) == 0x0F) {
                icp = true;
                int end = InosatTachoMessage.nextEnd(unitData, true);
                byte[] header = InosatTachoMessage.unescape(range(unitData, end + 1), true);
                byte[] message = tail(header, 10);
                tempIdFromUnit = (message[0] & 0xFF) | (message[1] & 0xFF) << 8;
                firmwareVersion = (message[2] & 0xFF) | (message[3] & 0xFF) << 8;
                unitProtocolVersion = header[0] & 0xFF;
                return;
            }
            int end = InosatTachoMessage.nextEnd(unitData, false);
            byte[] header = InosatTachoMessage.unescape(range(unitData, end + 1), false);
            byte[] message = tail(header, 15);
            tempIdFromUnit = (message[0] & 0xFF) << 8 | (message[1] & 0xFF);
            firmwareVersion = (message[2] & 0xFF) << 8 | (message[3] & 0xFF);
            unitProtocolVersion = message[5] & 0xFF;
        } catch (RuntimeException e) {
            LOGGER.warn("{}Cannot get tempId from:{}", icp ? "[ICP] " : "", InosatTachoMessage.hex(unitData), e);
        }
    }

    /** GetRange(0, count): throws when count is negative, as the C# with no end byte. */
    private static byte[] range(byte[] data, int count) {
        if (count < 0) {
            throw new IllegalArgumentException("Non-negative number required. (Parameter 'count')");
        }
        byte[] result = new byte[count];
        System.arraycopy(data, 0, result, 0, count);
        return result;
    }

    private static byte[] tail(byte[] data, int from) {
        byte[] result = new byte[data.length - from];
        System.arraycopy(data, from, result, 0, result.length);
        return result;
    }

    /** InstallationValidator.Validate: the connection was to check the installation of a unit. */
    private boolean validateInstallation() throws Exception {
        int deviceId = storage.installationDeviceId(tempIdFromUnit);
        if (deviceId <= 0) {
            return false;
        }
        send(new InosatTachoMessage(unitProtocolVersion, InosatTachoMessage.CCVU_OPEN_REMOTE_SESSION));
        byte[] data = new byte[UNIT_DATA_SIZE];
        int bytes = unit.read(data);
        if (bytes <= 0) {
            LOGGER.error("InstalationValidator - {} - Session Status Not Received", deviceId);
            storage.installationResult(deviceId, false, "Session Status Not Received");
            return true;
        }
        InosatTachoMessage message = InosatTachoMessage.decode(truncate(data, bytes));
        if (message.getResponseCode1() == 0x01) {
            LOGGER.warn("InstalationValidator - {} - Instalation OK", deviceId);
            storage.installationResult(deviceId, true, "Instalation OK");
        } else {
            LOGGER.error("InstalationValidator - {} - Failed to open Tacho session", deviceId);
            storage.installationResult(deviceId, false, "Failed to open Tacho session");
        }
        return true;
    }

    /** The session status answer without its frame bytes, not unescaped, in an array of the read length. */
    private byte[] truncate(byte[] data, int bytes) {
        byte[] result = new byte[bytes];
        if (unitProtocolVersion == VERSION_ICP) {
            System.arraycopy(data, 2, result, 0, bytes - 3);
        } else {
            System.arraycopy(data, 1, result, 0, bytes - 2);
        }
        return result;
    }

    private void send(InosatTachoMessage message) throws IOException {
        byte[] bytes = InosatTachoMessage.escape(message.toBytes(), icp);
        unit.write(bytes);
    }

    private void finalStatus(int status, int parentStatus, String result, InosatTachoMessage message)
            throws Exception {
        storage.changeStatusDetailsFinal(
                id, request.parentId, s3id, status, parentStatus, result, message, lastSw1, lastSw2);
    }

    /** processDownload_V2. */
    @SuppressWarnings("checkstyle:MethodLength")
    private void processDownload() throws Exception {
        try {
            storage.changeStatusDetails(id, UNIT_CONNECTED, null);
            Request data = storage.request(id);
            if (data != null) {
                request = data;
            }
            entityIdentifier = storage.entityIdentifier(request.type, request.entityId);
            LOGGER.info("{}#parentId:{} #type:{} #entityId:{} #entityIdentifier:{} #companyId:{}", logId(),
                    request.parentId, request.type, request.entityId, entityIdentifier, request.companyId);

            unit.setReadTimeout(DRIVER.equals(request.type) ? DRIVER_CONNECTION_TIMEOUT : UNIT_CONNECTION_TIMEOUT);

            sendSessionOpen();
            acceptSessionStatus();
            updateInstallation();

            if (!sessionOpened) {
                finalStatus(ERROR, PENDING, "Session not opened", null);
                return;
            }

            for (String candidate : storage.iccList(request.companyId)) {
                try {
                    icc = candidate;
                    sessionId = cardReader.lock(icc);
                    break;
                } catch (Exception e) {
                    LOGGER.warn("Failed to lock icc:{}. try with other", icc);
                }
            }
            if (sessionId == null || sessionId.isEmpty()) {
                finalStatus(ERROR, PENDING, "Failed to lock a card -> abort", null);
                return;
            }
            storage.session(id, icc, sessionId);

            byte[] cardAtr = cardReader.getAtr(sessionId);
            InosatTachoMessage atrMessage = new InosatTachoMessage(unitProtocolVersion,
                    InosatTachoMessage.CCVU_ATR_TO_VU);
            atrMessage.setAtr(cardAtr);
            send(atrMessage);
            lastMessageSent = atrMessage.toBytes();

            storage.changeStatusDetails(id, ON_AUTHENTICATION, null);

            ByteArrayOutputStream bytesRead = new ByteArrayOutputStream();
            while (sessionOpened && !wrongMessage) {
                byte[] buffer = new byte[UNIT_DATA_SIZE];
                count++;
                unitBytes = unit.read(buffer);
                if (unitBytes == 0) {
                    finalStatus(ERROR, PENDING, "No bytes to read", null);
                    return;
                }
                bytesRead.write(buffer, 0, unitBytes);
                while (bytesRead.size() > 0) {
                    byte[] pending = bytesRead.toByteArray();
                    int end = InosatTachoMessage.nextEnd(pending, icp);
                    if (end < 0) {
                        if (pending.length > MAX_MESSAGE_SIZE) {
                            throw new IOException("Message too long");
                        }
                        break;
                    }
                    byte[] received = InosatTachoMessage.unescape(range(pending, end + 1), icp);
                    bytesRead.reset();
                    bytesRead.write(pending, end + 1, pending.length - end - 1);

                    InosatTachoMessage message = InosatTachoMessage.decode(received);
                    switch (message.getMessageType()) {
                        case InosatTachoMessage.VUCC_POSITIVE_RESPONSE:
                            if (positiveResponse(message)) {
                                return;
                            }
                            break;
                        case InosatTachoMessage.VUCC_NEGATIVE_RESPONSE:
                            if (message.getResponseCode1() == 0x36 && message.getResponseCode2() == 0x31) {
                                LOGGER.warn("{}requestOutOfRange - continue process", logId());
                                continue;
                            } else if (message.getResponseCode1() == 0x36 && message.getResponseCode2() == 0x22) {
                                LOGGER.warn("{}conditionsNotCorrect - continue process", logId());
                                continue;
                            } else if (message.getResponseCode1() == 0x31 && message.getResponseCode2() == 0x7F) {
                                sendSessionOpen();
                                acceptSessionStatus();
                                if (sessionOpened) {
                                    unit.write(InosatTachoMessage.escape(lastMessageSent, icp));
                                } else {
                                    finalStatus(ERROR, PENDING, "Session was closed1", message);
                                    return;
                                }
                            } else {
                                sendSessionOpen();
                                acceptSessionStatus();
                                if (sessionOpened) {
                                    send(new InosatTachoMessage(unitProtocolVersion,
                                            InosatTachoMessage.CCVU_CLOSE_REM_AUTH));
                                    serverStatus = STATUS_CLOSED;
                                } else {
                                    finalStatus(ERROR, PENDING, "Session was closed2", message);
                                    return;
                                }
                            }
                            break;
                        case InosatTachoMessage.VUCC_REM_DATA_FILE_TRANSFER:
                            if (serverStatus == STATUS_REMDOWNLOAD) {
                                fileTransfer(message);
                            } else {
                                wrongMessage = true;
                            }
                            break;
                        case InosatTachoMessage.VUCC_REMOTE_TRANSFER_STATUS:
                            if (serverStatus == STATUS_REMDOWNLOAD) {
                                if (message.getResponseCode1() == request.lastTrep()) {
                                    send(new InosatTachoMessage(unitProtocolVersion,
                                            InosatTachoMessage.CCVU_REM_FILE_TRANSFER_STOP));
                                }
                                if (message.getResponseCode1() == 0x07) {
                                    processFile();
                                    return;
                                }
                            } else {
                                wrongMessage = true;
                            }
                            break;
                        default:
                            wrongMessage = true;
                            break;
                    }
                }
            }
            if (wrongMessage) {
                finalStatus(ERROR, PENDING, "Wrong message received", null);
                return;
            }
            if (!sessionOpened) {
                finalStatus(ERROR, PENDING, "Session was closed", null);
            }
        } catch (Exception e) {
            LOGGER.error("{}HandleDownloadRequest V2 - {}", logId(), message(e), e);
            finalStatus(ERROR, PENDING, "read " + count + " ts: " + (System.currentTimeMillis() - started)
                    + " lastSent: " + (lastSent != null ? lastSent : "") + " " + message(e), null);
        } finally {
            closeCardReader();
        }
    }

    /** VUCC_POSITIVE_RESPONSE; true when the download ends. */
    private boolean positiveResponse(InosatTachoMessage message) throws Exception {
        switch (serverStatus) {
            case STATUS_CLOSED:
                if (message.getResponseCode1() == 0x0A) {
                    finalStatus(ERROR, PENDING,
                            errorMessage != null ? errorMessage : "Remote Authentication Closed", message);
                    return true;
                }
                break;
            case STATUS_INIT:
                if (message.getResponseCode1() == 0x02) {
                    serverStatus = STATUS_AUTH;
                }
                break;
            case STATUS_AUTH:
                if (message.getResponseCode1() == 0x04) {
                    byte[] returned = cardReader.apdu(sessionId, message.getApdu());
                    storage.apdu(id, InosatTachoMessage.hex(message.getApdu()), InosatTachoMessage.hex(returned));
                    if (returned.length >= 2 && (returned[0] & 0xFF) == 0x81 && (returned[1] & 0xFF) == 0x81) {
                        cardDetails = cardDetails(returned);
                    }
                    if (returned.length < 2) {
                        throw new ArrayIndexOutOfBoundsException(); // APDUResponse
                    }
                    InosatTachoMessage answer = new InosatTachoMessage(unitProtocolVersion,
                            InosatTachoMessage.CCVU_APDU_TO_VU);
                    lastSw1 = returned[returned.length - 2] & 0xFF;
                    lastSw2 = returned[returned.length - 1] & 0xFF;
                    answer.setResponseCode1(lastSw1);
                    answer.setResponseCode2(lastSw2);
                    byte[] apdu = new byte[returned.length - 2];
                    System.arraycopy(returned, 0, apdu, 0, apdu.length);
                    answer.setApdu(apdu);
                    send(answer);
                    lastMessageSent = answer.toBytes();
                }
                if (message.getResponseCode1() == 0x06) {
                    serverStatus = STATUS_REQUEST_REMDOWNLOAD;
                    InosatTachoMessage answer = new InosatTachoMessage(unitProtocolVersion,
                            InosatTachoMessage.CCVU_REQ_REM_DOWNLOAD);
                    answer.setTrep(request.trep());
                    answer.setStart(request.start);
                    answer.setEnd(request.end);
                    answer.setDriverSlot(0x01);
                    send(answer);
                    lastMessageSent = answer.toBytes();
                }
                if (message.getResponseCode1() == 0x0E || message.getResponseCode1() == 0x0C
                        || message.getResponseCode1() == 0x10) {
                    errorMessage = String.format("Remote Authentication failed (%02X)", message.getResponseCode1());
                    send(new InosatTachoMessage(unitProtocolVersion, InosatTachoMessage.CCVU_CLOSE_REM_AUTH));
                    serverStatus = STATUS_CLOSED;
                }
                break;
            case STATUS_REQUEST_REMDOWNLOAD:
                if (message.getResponseCode1() == 0x08) {
                    serverStatus = STATUS_REMDOWNLOAD;
                    storage.changeStatusDetails(id, DOWNLOADING_FILES, null);
                    closeCardReader();
                }
                break;
            default:
                wrongMessage = true;
                break;
        }
        return false;
    }

    private void fileTransfer(InosatTachoMessage message) throws IOException {
        int trep = message.getTrep();
        if (currentTrep != trep) {
            currentTrep = trep;
            if (trep != 0x06) {
                fileVehicle.write(0x76);
                fileVehicle.write(trep);
            }
        } else if (message.getMsgC1() == 0 && message.getMsgC2() == 1) {
            ByteArrayOutputStream file = trep != 0x06 ? fileVehicle : fileCard;
            file.write(0x76);
            file.write(trep);
        }
        ByteArrayOutputStream file = trep != 0x06 ? fileVehicle : fileCard;
        if (file.size() > MAX_FILE_SIZE) {
            throw new IOException("File too long");
        }
        file.write(message.getData(), 0, message.getData().length);
    }

    private void processFile() throws Exception {
        DateTimeFormatter day = DateTimeFormatter.ofPattern("yyyyMMdd");
        String fileName = "TachoFile_" + entityIdentifier + "_" + request.start.format(day) + "_"
                + request.end.format(day) + ".tgd";
        byte[] content = (VEHICLE.equals(request.type) ? fileVehicle : fileCard).toByteArray();
        s3id = storage.putObject(String.valueOf(request.entityId), fileName, content);
        finalStatus(FINISHED, DONE, "Success", null);
        try {
            storage.downloaded(icc, cardDetails);
        } catch (Exception e) {
            // only information about the card: the download is already done
            LOGGER.warn("{}Failed to update the card details", logId(), e);
        }
    }

    private void sendSessionOpen() throws IOException {
        byte[] bytes = InosatTachoMessage.escape(
                new InosatTachoMessage(unitProtocolVersion, InosatTachoMessage.CCVU_OPEN_REMOTE_SESSION).toBytes(),
                icp);
        lastSent = InosatTachoMessage.hex(bytes);
        LOGGER.debug("{}icp: {} sending session open: {}", logId(), icp, lastSent);
        unit.write(bytes);
    }

    private void acceptSessionStatus() throws Exception {
        receiveFirstFromUnit();
        if (unitBytes <= 0) {
            sessionOpened = false;
            return;
        }
        InosatTachoMessage message = InosatTachoMessage.decode(truncate(unitData, unitBytes));
        if (message.getResponseCode1() == 0x01) {
            sessionOpened = true;
            storage.changeStatusDetails(id, UNIT_CONNECTED, "Session opened");
        } else {
            sessionOpened = false;
        }
    }

    private void updateInstallation() {
        try {
            if (VEHICLE.equals(request.type)) {
                storage.updateInstallation(request.entityId, sessionOpened);
            }
        } catch (Exception e) {
            LOGGER.warn("{}Failed to update type:{} entityId:{} valid:{}",
                    logId(), request.type, request.entityId, sessionOpened, e);
        }
    }

    private void closeCardReader() {
        try {
            if (sessionId != null && !sessionId.isEmpty()) {
                cardReader.unlock(sessionId);
                sessionId = null;
            }
        } catch (Exception e) {
            LOGGER.warn("{}Failed to close client connection", logId(), e);
        }
    }

    /** TachoUtils.GetCardDetails, null when it cannot be read. */
    static CardDetails cardDetails(byte[] bytes) {
        try {
            // in the C# order, any failure gives no details (issuing authority, issue and validity dates unused)
            String number = text(bytes, 4, 16);
            text(bytes, 21, 35);
            date(bytes, 56);
            date(bytes, 60);
            String expiryDate = date(bytes, 64);
            String company = trimEnd(name(bytes, 68));
            String prefix = text(bytes, 140, 2);
            String country = "es".equals(prefix) ? "Spain" : prefix;
            return new CardDetails(number, expiryDate, company, country);
        } catch (RuntimeException e) {
            LOGGER.warn("GetCardDetails Error - cannot get details from:{}", InosatTachoMessage.hex(bytes), e);
            return null;
        }
    }

    private static String text(byte[] bytes, int offset, int length) {
        if (offset + length > bytes.length) {
            throw new ArrayIndexOutOfBoundsException();
        }
        return new String(bytes, offset, length, StandardCharsets.UTF_8);
    }

    /** Name of the tachograph regulation: the code page (the ISO 8859 part number) and 35 characters. */
    private static String name(byte[] bytes, int offset) {
        if (offset + 36 > bytes.length) {
            throw new ArrayIndexOutOfBoundsException();
        }
        String charset = "ISO-8859-" + (bytes[offset] & 0xFF);
        return new String(bytes, offset + 1, 35,
                Charset.isSupported(charset) ? Charset.forName(charset) : StandardCharsets.ISO_8859_1);
    }

    private static String trimEnd(String s) {
        int end = s.length();
        while (end > 0 && (Character.isWhitespace(s.charAt(end - 1)) || Character.isSpaceChar(s.charAt(end - 1)))) {
            end--;
        }
        return s.substring(0, end);
    }

    private static String date(byte[] bytes, int offset) {
        if (offset + 4 > bytes.length) {
            throw new ArrayIndexOutOfBoundsException();
        }
        int timestamp = (bytes[offset] & 0xFF) << 24 | (bytes[offset + 1] & 0xFF) << 16
                | (bytes[offset + 2] & 0xFF) << 8 | (bytes[offset + 3] & 0xFF);
        return LocalDateTime.ofInstant(Instant.ofEpochSecond(timestamp), ZoneOffset.UTC)
                .format(DateTimeFormatter.ISO_LOCAL_DATE);
    }

    /** The .NET text of the errors seen in the result column; others keep the Java text. */
    static String message(Exception e) {
        if (e instanceof SocketTimeoutException) {
            return "Unable to read data from the transport connection: Connection timed out.";
        }
        if (e instanceof ArrayIndexOutOfBoundsException) {
            return "Index was outside the bounds of the array.";
        }
        return e.getMessage();
    }

}
