package org.traccar.protocol;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traccar.Context;
import org.traccar.config.Keys;
import org.traccar.model.Command;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ObjectCannedACL;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * The TachoServer timers and its database, S3 and command code, ported from TachoDownloadRequestWatcher,
 * DownloadsLauncher, InstallationValidator and TachoDownloadHelper. It starts with the {@link InosatTachoProtocol},
 * so only where inosattacho.port is set: it must not run while another TachoServer does, or both create and launch
 * the same downloads.
 */
public final class InosatTachoServer implements InosatTachoDownload.Storage {

    private static final Logger LOGGER = LoggerFactory.getLogger(InosatTachoServer.class);

    static final int DEFAULT_PORT = 9094;

    private static final int QUECLINK_DEVICE_TYPE = 37;
    private static final int ICP_DEVICE_TYPE = 22;

    private static final int REQUESTS_PERIOD = 5;
    private static final int INSTALLATIONS_PERIOD = 5;
    private static final int DOWNLOADS_PERIOD = 1;
    private static final int HEALTH_CHECK_PERIOD = 1;
    private static final int READERS_PERIOD = 5;

    private static final int TCP_REQUEST_TIMEOUT = 5;
    private static final int STUCK_TIMEOUT = 75;

    /** Column sizes: the database truncates silently, as it did for the C#, also when the driver is strict. */
    private static final int APDU_LENGTH = 100;
    private static final int ICC_LENGTH = 34;
    private static final int SESSION_LENGTH = 100;

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static InosatTachoServer instance;

    private final InosatTachoClient client;
    private final String bucket;
    private final ScheduledExecutorService executor = Executors.newScheduledThreadPool(5, r -> {
        Thread thread = new Thread(r, "inosat-tacho-timer");
        thread.setDaemon(true);
        return thread;
    });

    private S3Client s3;

    private InosatTachoServer(String clientUrl, String bucket) {
        this.client = new InosatTachoClient(clientUrl);
        this.bucket = bucket;
    }

    /** Once, from the protocol. Configuration errors are logged and leave the tacho part off. */
    static synchronized void start() {
        if (instance != null) {
            return;
        }
        String url = Context.getConfig().getString(Keys.INOSAT_TACHO_CLIENT_URL);
        String bucket = Context.getConfig().getString(Keys.INOSAT_TACHO_BUCKET);
        if (url == null || url.isEmpty() || bucket == null || bucket.isEmpty()) {
            LOGGER.error("Inosat tacho is off: inosattacho.clientUrl or inosattacho.bucket is not set");
            return;
        }
        InosatCommands.start();
        try {
            InosatTachoServer server = new InosatTachoServer(url, bucket);
            server.schedule();
            instance = server;
        } catch (RuntimeException e) {
            LOGGER.error("Inosat tacho is off", e);
        }
    }

    static InosatTachoServer getInstance() {
        return instance;
    }

    InosatTachoClient getClient() {
        return client;
    }

    private void schedule() {
        executor.scheduleAtFixedRate(guard("Manage Requests", this::manageRequests),
                0, REQUESTS_PERIOD, TimeUnit.MINUTES);
        executor.scheduleAtFixedRate(guard("ValidateInstalations", this::validateInstallations),
                0, INSTALLATIONS_PERIOD, TimeUnit.MINUTES);
        executor.scheduleAtFixedRate(guard("Tacho Downloads", this::launchDownloads),
                0, DOWNLOADS_PERIOD, TimeUnit.MINUTES);
        executor.scheduleAtFixedRate(guard("TachoClient HealthCheck", this::healthCheck),
                0, HEALTH_CHECK_PERIOD, TimeUnit.MINUTES);
        executor.scheduleAtFixedRate(guard("TachoClient Readers Update", this::readersUpdate),
                0, READERS_PERIOD, TimeUnit.MINUTES);
        LOGGER.warn("Inosat tacho started");
    }

    private interface Task {
        void run() throws Exception;
    }

    /** A failed run is logged and the next one still happens. */
    private static Runnable guard(String name, Task task) {
        return () -> {
            try {
                LOGGER.debug("{} Start", name);
                task.run();
                LOGGER.debug("{} End", name);
            } catch (Throwable e) {
                LOGGER.error("{} failed", name, e);
            }
        };
    }

    private static Connection connection() throws SQLException {
        return Context.getDataManager().getDataSource().getConnection();
    }

    // TachoDownloadRequestWatcher

    private void manageRequests() throws Exception {
        checkStuckDetails();
        reinsertFailedRequests();
        createAutomaticRequests();
        createAutomaticRequestsDrivers();
    }

    private void checkStuckDetails() throws Exception {
        List<Object[]> rows = new ArrayList<>();
        try (Connection connection = connection();
                PreparedStatement statement = connection.prepareStatement("SELECT id, status, parentid,"
                        + " DATE_FORMAT(laststatuschange, '%Y-%m-%d %H:%i:%s')"
                        + " FROM tacho_remotedownload_details WHERE status IN (1, 2, 3, 4)");
                ResultSet resultSet = statement.executeQuery()) {
            while (resultSet.next()) {
                rows.add(new Object[] {
                    resultSet.getInt(1), resultSet.getInt(2), resultSet.getInt(3),
                    LocalDateTime.parse(resultSet.getString(4), DATE_TIME)});
            }
        }
        for (Object[] row : rows) {
            int id = (Integer) row[0];
            int parentId = (Integer) row[2];
            LocalDateTime change = (LocalDateTime) row[3];
            LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
            if ((Integer) row[1] == InosatTachoDownload.START_REQUEST_SENT) {
                if (now.isAfter(change.plusMinutes(TCP_REQUEST_TIMEOUT))) {
                    changeStatusDetailsFinal(id, parentId, null, InosatTachoDownload.ERROR,
                            InosatTachoDownload.PENDING, "Tcp request lost", null, 0, 0);
                }
            } else if (now.isAfter(change.plusMinutes(STUCK_TIMEOUT))) {
                changeStatusDetailsFinal(id, parentId, null, InosatTachoDownload.ERROR,
                        InosatTachoDownload.PENDING, "Request Stuck", null, 0, 0);
            }
        }
    }

    private void reinsertFailedRequests() throws SQLException {
        List<Integer> ids = new ArrayList<>();
        try (Connection connection = connection();
                PreparedStatement statement = connection.prepareStatement(
                        "SELECT id FROM tacho_remotedownload WHERE status = 0 AND id NOT IN"
                                + " (SELECT parentid FROM tacho_remotedownload_details WHERE status = 0)");
                ResultSet resultSet = statement.executeQuery()) {
            while (resultSet.next()) {
                ids.add(resultSet.getInt(1));
            }
        }
        for (int id : ids) {
            execute("INSERT INTO tacho_remotedownload_details (parentid) VALUES (?)", id);
        }
    }

    private void createAutomaticRequests() throws SQLException {
        createRequests("SELECT type, entityid, companyid"
                + " FROM tacho_remotedownload d1"
                + " WHERE STATUS = 2"
                + " AND NOT EXISTS (SELECT 0 FROM tacho_remotedownload d2 WHERE d1.type = d2.type"
                + " AND d1.entityid = d2.entityid AND d2.status IN (0,1))"
                + " AND (d1.`type` = 'D'"
                + " OR d1.entityid IN (SELECT deviceid FROM bo_device_details WHERE TachoProtocolId != 0)"
                + " OR d1.entityid IN (SELECT id FROM tc_devices WHERE attributes->>'$.deviceType' = 37))"
                + " GROUP BY type, entityid"
                + " HAVING MAX(requestdate) < DATE_ADD(CURRENT_TIMESTAMP, INTERVAL -15 DAY)", null);
    }

    private void createAutomaticRequestsDrivers() throws SQLException {
        createRequests("SELECT DISTINCT 'D', t.id, t.companyid"
                + " FROM (SELECT DISTINCT dr.id, d.attributes->>'$.clientId' AS companyid"
                + " FROM tc_drivers dr"
                + " INNER JOIN tc_devices d ON d.attributes->>'$.lastDriverUniqueId'"
                + " COLLATE utf8mb4_general_ci = dr.uniqueId"
                + " LEFT JOIN tacho_remotedownload t ON dr.id = t.entityid AND t.`type` = 'D'"
                + " WHERE dr.uniqueid REGEXP '^[A-Z0-9][0-9]{15}$'"
                + " AND t.entityid IS NULL) t"
                + " INNER JOIN tacho_remotedownload_card c ON t.companyid = c.companyid", "D");
    }

    /** Rows (type, entityid, companyid): the last 30 days, all the vehicle files or the driver card. */
    private static void createRequests(String query, String type) throws SQLException {
        List<Object[]> rows = new ArrayList<>();
        try (Connection connection = connection();
                PreparedStatement statement = connection.prepareStatement(query);
                ResultSet resultSet = statement.executeQuery()) {
            while (resultSet.next()) {
                rows.add(new Object[] {
                    type != null ? type : resultSet.getString(1), resultSet.getInt(2), resultSet.getInt(3)});
            }
        }
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        for (Object[] row : rows) {
            int vehicle = InosatTachoDownload.VEHICLE.equals(row[0]) ? 1 : 0;
            try (Connection connection = connection()) {
                try (PreparedStatement statement = connection.prepareStatement("INSERT INTO tacho_remotedownload("
                        + "type, entityid, companyid, startdate, enddate, fileOverview, fileActivities,"
                        + " fileEventsandFaults, fileDetailedSpeed, fileTechnicalData, fileCardDownload, automatic)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1)")) {
                    set(statement, row[0], row[1], row[2], today.minusDays(30).toString(),
                            today.minusDays(1).toString(), vehicle, vehicle, vehicle, vehicle, vehicle, 1 - vehicle);
                    statement.executeUpdate();
                }
                try (PreparedStatement statement = connection.prepareStatement(
                        "INSERT INTO tacho_remotedownload_details(parentid) VALUE(LAST_INSERT_ID())")) {
                    statement.executeUpdate();
                }
            }
        }
    }

    // InstallationValidator

    private void validateInstallations() throws Exception {
        List<Integer> devices = new ArrayList<>();
        try (Connection connection = connection();
                PreparedStatement statement = connection.prepareStatement("SELECT i.deviceid"
                        + " FROM tacho_installation i INNER JOIN tc_positions_last l ON l.deviceid = i.deviceid"
                        + " AND l.fixtime > DATE_ADD(CURRENT_TIMESTAMP, INTERVAL -2 MINUTE)"
                        + " AND l.attributes->>'$.ignition' = 'true' WHERE i.status = 0");
                ResultSet resultSet = statement.executeQuery()) {
            while (resultSet.next()) {
                devices.add(resultSet.getInt(1));
            }
        }
        for (int deviceId : devices) {
            int deviceType = -1;
            String imei = "";
            try (Connection connection = connection();
                    PreparedStatement statement = connection.prepareStatement("SELECT"
                            + " attributes->>'$.deviceType', uniqueId FROM tc_devices WHERE id = ?")) {
                statement.setInt(1, deviceId);
                try (ResultSet resultSet = statement.executeQuery()) {
                    while (resultSet.next()) {
                        if (resultSet.getString(1) != null) {
                            deviceType = resultSet.getInt(1);
                        }
                        imei = resultSet.getString(2);
                    }
                }
            }
            if (deviceType == QUECLINK_DEVICE_TYPE) {
                continue;
            }
            execute("UPDATE tacho_installation SET status = 1, result = 'tcp request sent' WHERE deviceid = ?",
                    deviceId);
            LOGGER.warn("InstalationValidator - {} - tcp request sent", deviceId);
            sendCommand(imei, deviceId, deviceType);
        }
    }

    // DownloadsLauncher

    private void launchDownloads() throws Exception {
        launch("SELECT d.id, d.parentid, t.entityid AS deviceid, z.attributes->>'$.deviceType' AS deviceType,"
                + " z.uniqueId AS imei"
                + " FROM tacho_remotedownload_details d"
                + " INNER JOIN tacho_remotedownload t ON d.parentid = t.id"
                + " INNER JOIN tc_positions_last l ON t.type = 'V' AND l.deviceid = t.entityid"
                + " AND l.fixtime > DATE_ADD(CURRENT_TIMESTAMP, INTERVAL -2 MINUTE)"
                + " AND l.attributes->>'$.ignition' = 'true'"
                + " INNER JOIN tc_devices z ON l.deviceid = z.id"
                + " WHERE d.status = 0 ORDER BY d.id");
        launch("SELECT d.id, d.parentid, l.deviceid, z.attributes->>'$.deviceType' AS deviceType,"
                + " z.uniqueId AS imei"
                + " FROM tacho_remotedownload_details d"
                + " INNER JOIN tacho_remotedownload t ON d.parentid = t.id"
                + " INNER JOIN tc_drivers dr ON dr.id = t.entityid"
                + " INNER JOIN tc_positions_last l ON t.type = 'D'"
                + " AND l.attributes->>'$.driverUniqueId' = dr.uniqueid"
                + " AND l.fixtime > DATE_ADD(CURRENT_TIMESTAMP, INTERVAL -2 MINUTE)"
                + " AND l.attributes->>'$.ignition' = 'true'"
                + " INNER JOIN tc_devices z ON l.deviceid = z.id"
                + " WHERE d.status = 0 ORDER BY d.id");
    }

    private void launch(String query) throws Exception {
        List<Object[]> rows = new ArrayList<>();
        boolean noDeviceType = false;
        try (Connection connection = connection();
                PreparedStatement statement = connection.prepareStatement(query);
                ResultSet resultSet = statement.executeQuery()) {
            while (resultSet.next()) {
                int deviceType = resultSet.getInt(4);
                if (resultSet.wasNull()) {
                    noDeviceType = true; // as the C#: the rows before it are launched, the others are not
                    break;
                }
                rows.add(new Object[] {resultSet.getInt(1), resultSet.getInt(2), resultSet.getInt(3),
                    deviceType, resultSet.getString(5)});
            }
        }
        for (Object[] row : rows) {
            int id = (Integer) row[0];
            int parentId = (Integer) row[1];
            int deviceType = (Integer) row[3];
            try {
                execute("UPDATE tacho_remotedownload SET status=? WHERE id=?",
                        InosatTachoDownload.PROCESSING, parentId);
                LOGGER.debug("(id: {}) tcp request sent", id);
                changeStatusDetails(id, InosatTachoDownload.START_REQUEST_SENT, null);
                if (deviceType == QUECLINK_DEVICE_TYPE) {
                    sendQueclinkRequest(id, (Integer) row[2]);
                } else {
                    sendCommand((String) row[4], id, deviceType);
                }
            } catch (Exception e) {
                String text = "queclink download request: Failed - " + InosatTachoDownload.message(e);
                LOGGER.error("(id: {}) {}", id, text, e);
                changeStatusDetailsFinal(id, parentId, null, InosatTachoDownload.ERROR,
                        InosatTachoDownload.PENDING, text, null, 0, 0);
            }
        }
        if (noDeviceType) {
            throw new IllegalStateException("Data is Null. This method or property cannot be called on Null values.");
        }
    }

    /**
     * SendCommandToReceiver: 99-ip-ip-ip-ip-port-port-protocol-tempid-tempid in the commands queue. The unit's
     * connection is tunnelled to this address by {@link InosatTachoTunnel}.
     */
    private static void sendCommand(String imei, int id, int deviceType) throws Exception {
        InosatCommands commands = InosatCommands.getInstance();
        if (commands == null) {
            throw new IllegalStateException("Inosat commands are off");
        }
        String address = Context.getConfig().getString(Keys.INOSAT_CONFIG_SERVER_ADDRESS);
        if (address == null || address.isEmpty()) {
            throw new IllegalStateException("inosatconfig.serverAddress is not set");
        }
        byte[] ip = null;
        for (InetAddress candidate : InetAddress.getAllByName(address)) {
            if (candidate instanceof Inet4Address) {
                ip = candidate.getAddress();
                break;
            }
        }
        if (ip == null) {
            throw new IllegalStateException("inosatconfig.serverAddress has no IPv4 address");
        }
        commands.publish(imei, command(ip, Context.getConfig().getInteger("inosattacho.port", DEFAULT_PORT),
                deviceType, id));
    }

    static String command(byte[] ip, int port, int deviceType, int id) {
        int tempId = id % 65535;
        return InosatTachoMessage.hex(new byte[] {(byte) 0x99, ip[0], ip[1], ip[2], ip[3],
            (byte) (port / 256), (byte) (port % 256), (byte) (deviceType == ICP_DEVICE_TYPE ? 0x0A : 0x09),
            (byte) (tempId / 256), (byte) (tempId % 256)});
    }

    /** SendRequestQueclink: the C# used the Traccar API for the same custom command. */
    private void sendQueclinkRequest(int id, int deviceId) throws Exception {
        InosatTachoDownload.Request request = request(id);
        if (request == null) {
            throw new IllegalStateException("No tacho request for details " + id);
        }
        Command command = new Command();
        command.setType(Command.TYPE_CUSTOM);
        command.setDeviceId(deviceId);
        command.setDescription("Tacho Download");
        command.set(Command.KEY_DATA, queclinkCommand(id, request));
        Context.getCommandsManager().sendCommand(command);
    }

    static String queclinkCommand(int id, InosatTachoDownload.Request request) {
        DateTimeFormatter format = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
        String requestId = String.format("%04X", id % 65535);
        int files = InosatTachoDownload.VEHICLE.equals(request.getType()) ? 1 : 2;
        int mask = (request.isActivities() ? 1 : 0) + (request.isEventsAndFaults() ? 2 : 0)
                + (request.isDetailedSpeed() ? 4 : 0) + (request.isTechnicalData() ? 8 : 0);
        return "AT+GTTTR=gv355ceu,0," + requestId + ",1," + files + "," + request.getStart().format(format) + ","
                + request.getEnd().format(format) + "," + String.format("%X", mask) + ",,," + requestId + "$";
    }

    // card reader server

    private void healthCheck() throws SQLException {
        if (client.healthCheck()) {
            execute("UPDATE tacho_client_healthcheck SET last_success = NOW()");
        }
    }

    private void readersUpdate() throws Exception {
        InosatTachoClient.ReaderInfo[] readers = client.readers();
        execute("TRUNCATE TABLE tacho_remotedownload_reader");
        if (readers.length > 0) {
            try (Connection connection = connection();
                    PreparedStatement statement = connection.prepareStatement(
                            "INSERT INTO tacho_remotedownload_reader(name, hascard, icc, error) VALUES (?, ?, ?, ?)")) {
                for (InosatTachoClient.ReaderInfo reader : readers) {
                    set(statement, reader.getName(), reader.getHasCard() ? 1 : 0,
                            reader.getIcc() != null ? reader.getIcc() : "",
                            reader.getError() != null ? reader.getError() : "");
                    statement.addBatch();
                }
                statement.executeBatch();
            }
            execute("INSERT INTO tacho_remotedownload_card(icc, lastcheck, lastreader)"
                    + " (SELECT icc, lastUpdate, name FROM tacho_remotedownload_reader WHERE hasCard = 1 AND icc <> '')"
                    + " ON DUPLICATE KEY UPDATE lastcheck=VALUES(lastcheck), lastreader=VALUES(lastreader)");
        }
    }

    // TachoDownloadHelper and the queries of TachoDownload

    @Override
    public int detailsId(int tempId) throws SQLException {
        Integer id = queryInteger(
                "SELECT id FROM tacho_remotedownload_details WHERE status = 1 AND id%65535 = ?", tempId);
        return id != null ? id : 0;
    }

    @Override
    public InosatTachoDownload.Request request(int detailsId) throws SQLException {
        try (Connection connection = connection();
                PreparedStatement statement = connection.prepareStatement("SELECT id, type, companyid, entityid,"
                        + " DATE_FORMAT(startdate, '%Y-%m-%d %H:%i:%s'), DATE_FORMAT(enddate, '%Y-%m-%d %H:%i:%s'),"
                        + " fileOverview, fileActivities, fileEventsandFaults, fileDetailedSpeed, fileTechnicalData,"
                        + " fileCardDownload FROM tacho_remotedownload"
                        + " WHERE id = (SELECT parentid FROM tacho_remotedownload_details WHERE id = ?)")) {
            statement.setInt(1, detailsId);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()) {
                    return null;
                }
                boolean[] files = new boolean[6];
                for (int i = 0; i < files.length; i++) {
                    files[i] = resultSet.getBoolean(7 + i);
                }
                return new InosatTachoDownload.Request(
                        resultSet.getInt(1), resultSet.getString(2), resultSet.getInt(3), resultSet.getInt(4),
                        LocalDateTime.parse(resultSet.getString(5), DATE_TIME),
                        LocalDateTime.parse(resultSet.getString(6), DATE_TIME), files);
            }
        }
    }

    @Override
    public String entityIdentifier(String type, int entityId) throws SQLException {
        String value = queryString(InosatTachoDownload.VEHICLE.equals(type)
                ? "SELECT attributes->>'$.license_plate' FROM tc_devices WHERE id = ?"
                : "SELECT uniqueid FROM tc_drivers WHERE id = ?", entityId);
        return value != null ? value : String.valueOf(entityId);
    }

    @Override
    public void changeStatusDetails(int id, int status, String text) throws SQLException {
        LOGGER.warn("{} - {}{}", id, status, text != null ? " - " + text : "");
        if (status == InosatTachoDownload.ERROR && text != null && !text.isEmpty()) {
            execute("UPDATE tacho_remotedownload_details SET status=?, laststatuschange=now(), result=? WHERE id=?",
                    status, text, id);
        } else {
            execute("UPDATE tacho_remotedownload_details SET status=?, laststatuschange=now() WHERE id=?",
                    status, id);
        }
    }

    @Override
    @SuppressWarnings("checkstyle:ParameterNumber")
    public void changeStatusDetailsFinal(int id, int parentId, String s3id, int status, int parentStatus,
            String result, InosatTachoMessage message, int lastSw1, int lastSw2) throws SQLException {
        LOGGER.warn("{} - {} - {}", id, status,
                status == InosatTachoDownload.FINISHED ? s3id : result);
        execute("UPDATE tacho_remotedownload_details SET status=?, enddate=now(), result=?, laststatuschange=now(),"
                + " lastMessageType=?, lastResponseCode1=?, lastResponseCode2=?, unitLastResponseCode1=?,"
                + " unitLastResponseCode2=? WHERE id=?", status, result,
                message == null ? "" : hex(message.getMessageType()), hex(lastSw1), hex(lastSw2),
                message == null ? "" : hex(message.getResponseCode1()),
                message == null ? "" : hex(message.getResponseCode2()), id);
        if (parentStatus == InosatTachoDownload.DONE) {
            execute("UPDATE tacho_remotedownload SET status=?, s3id=?, conclusiondate=now() WHERE id=?",
                    parentStatus, s3id, parentId);
        } else {
            execute("UPDATE tacho_remotedownload SET status=? WHERE id=?", parentStatus, parentId);
        }
    }

    private static String hex(int value) {
        return String.format("%02X", value);
    }

    @Override
    public List<String> iccList(int companyId) throws SQLException {
        List<String> result = new ArrayList<>();
        try (Connection connection = connection();
                PreparedStatement statement = connection.prepareStatement("SELECT c.icc"
                        + " FROM tacho_remotedownload_card c INNER JOIN tacho_remotedownload_reader r ON c.icc = r.icc"
                        + " WHERE c.companyId = ?")) {
            statement.setInt(1, companyId);
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    result.add(resultSet.getString(1));
                }
            }
        }
        return result;
    }

    @Override
    public void session(int id, String icc, String sessionId) throws SQLException {
        execute("UPDATE tacho_remotedownload_details SET icc=?, sessionid=? WHERE id = ?",
                truncate(icc, ICC_LENGTH), truncate(sessionId, SESSION_LENGTH), id);
    }

    @Override
    public void apdu(int id, String apdu, String response) throws SQLException {
        execute("INSERT INTO tacho_remotedownload_details_apdu(details_id, apdu, response) VALUES(?, ?, ?)",
                id, truncate(apdu, APDU_LENGTH), truncate(response, APDU_LENGTH));
    }

    private static String truncate(String value, int length) {
        return value != null && value.length() > length ? value.substring(0, length) : value;
    }

    @Override
    public void updateInstallation(int deviceId, boolean valid) throws SQLException {
        if (queryInteger("SELECT deviceid FROM tacho_installation WHERE deviceid = ? AND valid = ?",
                deviceId, valid ? 1 : 0) == null) {
            LOGGER.warn("tacho_installation update deviceid:{} valid:{}", deviceId, valid);
            execute("INSERT INTO tacho_installation(deviceid, status, valid, result) VALUES(?, 2, ?, ?)"
                    + " ON DUPLICATE KEY UPDATE status=VALUES(status), valid=VALUES(valid), result=VALUES(result)",
                    deviceId, valid ? 1 : 0, valid ? "Instalation OK" : "Failed to open Tacho session");
        }
    }

    @Override
    public int installationDeviceId(int tempId) throws SQLException {
        Integer id = queryInteger(
                "SELECT deviceid FROM tacho_installation WHERE status = 1 AND deviceid%65535 = ?", tempId);
        return id != null ? id : -1;
    }

    @Override
    public void installationResult(int deviceId, boolean valid, String result) throws SQLException {
        execute("UPDATE tacho_installation SET status = 2, valid = ?, result = ? WHERE deviceid = ?",
                valid ? 1 : 0, result, deviceId);
    }

    @Override
    public String putObject(String folder, String fileName, byte[] content) {
        synchronized (this) {
            if (s3 == null) {
                s3 = S3Client.builder()
                        .region(Region.US_EAST_1)
                        .httpClientBuilder(UrlConnectionHttpClient.builder())
                        .build();
            }
        }
        String key = folder + "/" + UUID.randomUUID() + "/" + fileName;
        s3.putObject(PutObjectRequest.builder()
                .bucket(bucket).key(key).acl(ObjectCannedACL.PUBLIC_READ).build(), RequestBody.fromBytes(content));
        return "https://" + bucket + ".s3.amazonaws.com/" + key;
    }

    @Override
    public void downloaded(String icc, InosatTachoDownload.CardDetails card) throws SQLException {
        execute("CALL tacho_last_download(?)", icc);
        if (card != null) {
            execute("UPDATE tacho_remotedownload_card SET number=?, country=?, company=?, expiration=?"
                    + " WHERE icc=?", card.getNumber(), card.getCountry(), card.getCompany(), card.getExpiryDate(),
                    icc);
        }
    }

    // JDBC helpers

    private static void set(PreparedStatement statement, Object... values) throws SQLException {
        for (int i = 0; i < values.length; i++) {
            statement.setObject(i + 1, values[i]);
        }
    }

    private static void execute(String sql, Object... values) throws SQLException {
        try (Connection connection = connection();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            set(statement, values);
            statement.execute();
        }
    }

    private static Integer queryInteger(String sql, Object... values) throws SQLException {
        try (Connection connection = connection();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            set(statement, values);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? (Integer) resultSet.getInt(1) : null;
            }
        }
    }

    /** ExecuteScalar and ToString: null when there is no row, empty when the value is null. */
    private static String queryString(String sql, Object... values) throws SQLException {
        try (Connection connection = connection();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            set(statement, values);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()) {
                    return null;
                }
                String value = resultSet.getString(1);
                return value != null ? value : "";
            }
        }
    }

}
