package org.traccar.protocol;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.Test;
import org.traccar.NetworkMessage;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class InosatTachoDownloadTest {

    private static final int DETAILS_ID = 70000; // temporary id 4465
    private static final int TEMP_ID = DETAILS_ID % 65535;

    private final Deque<byte[]> input = new ArrayDeque<>();
    private final List<String> sent = new ArrayList<>();
    private final List<String> log = new ArrayList<>();
    private boolean icp;
    private int installation = -1;
    private boolean download = true;
    private byte[] file;

    private final InosatTachoDownload.Unit unit = new InosatTachoDownload.Unit() {
        @Override
        public int read(byte[] buffer) throws IOException {
            byte[] data = input.poll();
            if (data == null) {
                throw new SocketTimeoutException();
            }
            System.arraycopy(data, 0, buffer, 0, data.length);
            return data.length;
        }

        @Override
        public void setReadTimeout(int timeout) {
            log.add("timeout " + timeout);
        }

        @Override
        public void write(byte[] bytes) {
            sent.add(InosatTachoMessage.hex(bytes));
        }
    };

    private final InosatTachoDownload.CardReader reader = new InosatTachoDownload.CardReader() {
        @Override
        public String lock(String icc) throws IOException {
            if (icc.equals("busy")) {
                throw new IOException("busy");
            }
            return "session";
        }

        @Override
        public byte[] getAtr(String sessionId) {
            return new byte[] {0x3B, (byte) 0xFF};
        }

        @Override
        public byte[] apdu(String sessionId, byte[] apdu) {
            log.add("card " + InosatTachoMessage.hex(apdu));
            return new byte[] {0x11, (byte) 0x90, 0x00};
        }

        @Override
        public void unlock(String sessionId) {
            log.add("unlock");
        }
    };

    private final InosatTachoDownload.Storage storage = new InosatTachoDownload.Storage() {
        @Override
        public int detailsId(int tempId) {
            assertEquals(TEMP_ID, tempId);
            return download ? DETAILS_ID : 0;
        }

        @Override
        public InosatTachoDownload.Request request(int detailsId) {
            return new InosatTachoDownload.Request(1, "V", 2, 3, LocalDateTime.of(2026, 1, 1, 0, 0),
                    LocalDateTime.of(2026, 1, 31, 0, 0), new boolean[] {true, true, false, false, false, false});
        }

        @Override
        public String entityIdentifier(String type, int entityId) {
            return "AA-00-AA";
        }

        @Override
        public void changeStatusDetails(int id, int status, String text) {
            log.add("status " + status);
        }

        @Override
        public void changeStatusDetailsFinal(int id, int parentId, String s3id, int status, int parentStatus,
                String result, InosatTachoMessage message, int lastSw1, int lastSw2) {
            log.add("final " + status + " " + parentStatus + " " + result.replaceAll("ts: \\d+", "ts: N")
                    + " " + String.format("%02X%02X", lastSw1, lastSw2));
        }

        @Override
        public List<String> iccList(int companyId) {
            return Arrays.asList("busy", "free");
        }

        @Override
        public void session(int id, String icc, String sessionId) {
            log.add("session " + icc);
        }

        @Override
        public void apdu(int id, String apdu, String response) {
            log.add("apdu " + apdu + " " + response);
        }

        @Override
        public void updateInstallation(int deviceId, boolean valid) {
            log.add("installation " + deviceId + " " + valid);
        }

        @Override
        public int installationDeviceId(int tempId) {
            return installation;
        }

        @Override
        public void installationResult(int deviceId, boolean valid, String result) {
            log.add(deviceId + " " + valid + " " + result);
        }

        @Override
        public String putObject(String folder, String fileName, byte[] content) {
            file = content;
            return folder + "/" + fileName;
        }

        @Override
        public void downloaded(String icc, InosatTachoDownload.CardDetails cardDetails) {
            log.add("downloaded " + icc + " " + (cardDetails != null));
            if (cardUpdateFails) {
                throw new IllegalStateException("card update");
            }
        }
    };

    private boolean cardUpdateFails;

    private void run() {
        new InosatTachoDownload(unit, reader, storage).run();
    }

    private void connect() {
        input.add(icp ? InosatTachoTunnel.openMessage(10, TEMP_ID) : InosatTachoTunnel.message(9, TEMP_ID));
    }

    /** A message from the unit: the type and what follows it at the offsets the server reads. */
    private byte[] message(int type, int... contents) {
        byte[] message = new byte[(icp ? 10 : 15) + contents.length + (icp ? 2 : 1)];
        message[0] = (byte) (icp ? 10 : 9);
        message[icp ? 9 : 4] = (byte) type;
        for (int i = 0; i < contents.length; i++) {
            message[(icp ? 10 : 15) + i] = (byte) contents[i];
        }
        if (icp) {
            return InosatTachoMessage.escape(message, true);
        }
        byte[] framed = new byte[message.length + 2];
        framed[0] = (byte) 0xFE;
        System.arraycopy(message, 0, framed, 1, message.length);
        framed[framed.length - 1] = (byte) 0xFF;
        return InosatTachoMessage.escape(framed, false);
    }

    private void download() {
        connect();
        input.add(message(0x54, 0x01));
        input.add(message(0x50, 0x02, 0));
        input.add(message(0x50, 0x04, 2, 0xA0, 0xFF));
        input.add(message(0x50, 0x06, 0));
        input.add(message(0x50, 0x08, 0));
        byte[] first = message(0x52, 0x01, 1, 0, 2, 0xFE, 0x05);
        input.add(Arrays.copyOf(first, 8)); // in two reads
        input.add(Arrays.copyOfRange(first, 8, first.length));
        input.add(message(0x51, 0x36, 0x31)); // no data for a day, goes on
        input.add(message(0x52, 0x02, 1, 0, 1, 0x33));
        input.add(message(0x53, 0x02));
        input.add(message(0x53, 0x07));
        run();

        assertArrayEquals(new byte[] {0x76, 1, (byte) 0xFE, 5, 0x76, 2, 0x33}, file);
        assertEquals(Arrays.asList("status 2", "timeout 50000", "status 2", "installation 3 true", "session free",
                "status 3", "card A0-FF", "apdu A0-FF 11-90-00", "status 4", "unlock", "final 5 2 Success 9000",
                "downloaded free false"), log);
        assertTrue(input.isEmpty());
    }

    @Test
    public void testDownload() {
        download();
        assertEquals(Arrays.asList(
                "FE-09-00-00-55-5C-FF",
                "FE-09-00-00-50-02-3B-FE-FF-9F-FF",
                "FE-09-00-00-51-00-90-01-11-D8-FF",
                "FE-09-00-00-52-03-00-B9-55-69-00-46-7D-69-01-8E-FF",
                "FE-09-00-00-54-5D-FF"), sent);
    }

    @Test
    public void testCardUpdateFailureKeepsDownloadDone() {
        cardUpdateFails = true;
        download();
    }

    @Test
    public void testDownloadIcp() {
        icp = true;
        download();
        assertEquals(5, sent.size());
        // same framing and CRC as the ICP messages of InosatOpenConfig: 0F 0F, version, type, CRC, 04
        byte[] open = InosatTachoMessage.unescape(InosatTachoMessage.fromHex(sent.get(0)), true);
        assertEquals("0A-55", InosatTachoMessage.hex(Arrays.copyOf(open, 2)));
        assertEquals(4, open.length);
        assertTrue(sent.get(0).startsWith("0F-0F-0A-55-") && sent.get(0).endsWith("-04"));
    }

    @Test
    public void testAuthenticationFailed() {
        connect();
        input.add(message(0x54, 0x01));
        input.add(message(0x50, 0x02, 0));
        input.add(message(0x50, 0x0E, 0));
        input.add(message(0x50, 0x0A, 0));
        run();
        assertEquals("FE-09-00-00-53-5A-FF", sent.get(sent.size() - 1));
        assertEquals("final 6 0 Remote Authentication failed (0E) 0000", log.get(log.size() - 2));
        assertEquals("unlock", log.get(log.size() - 1));
    }

    @Test
    public void testSessionNotOpened() {
        connect();
        input.add(message(0x54, 0x00));
        run();
        assertEquals("final 6 0 Session not opened 0000", log.get(log.size() - 1));
    }

    @Test
    public void testTimeout() {
        connect();
        run();
        assertEquals("final 6 0 read 2 ts: N lastSent: FE-09-00-00-55-5C-FF Unable to read data from the transport"
                + " connection: Connection timed out. 0000", log.get(log.size() - 1));
    }

    @Test
    public void testInstallation() {
        download = false;
        installation = 5;
        connect();
        input.add(message(0x54, 0x01));
        run();
        connect();
        input.add(message(0x54, 0x00));
        run();
        connect();
        input.add(new byte[0]);
        run();
        assertEquals(Arrays.asList("5 true Instalation OK", "5 false Failed to open Tacho session",
                "5 false Session Status Not Received"), log);
    }

    @Test
    public void testNotTacho() {
        input.add("GET / HTTP/1.1\r\n".getBytes(StandardCharsets.US_ASCII));
        run();
        input.add(new byte[0]); // health check
        run();
        assertEquals(Collections.emptyList(), sent);
        assertEquals(Collections.emptyList(), log);
    }

    @Test
    public void testCommands() {
        byte[] ip = {(byte) 192, 0, 2, 1};
        assertEquals("99-C0-00-02-01-23-86-09-11-71", InosatTachoServer.command(ip, 9094, 1, DETAILS_ID));
        assertEquals("99-C0-00-02-01-23-86-0A-11-71", InosatTachoServer.command(ip, 9094, 22, DETAILS_ID));
        InosatTachoDownload.Request request = new InosatTachoDownload.Request(1, "V", 2, 3,
                LocalDateTime.of(2026, 1, 1, 0, 0), LocalDateTime.of(2026, 1, 31, 0, 0),
                new boolean[] {true, true, true, true, true, false});
        assertEquals("AT+GTTTR=gv355ceu,0,1171,1,1,20260101000000,20260131000000,F,,,1171$",
                InosatTachoServer.queclinkCommand(DETAILS_ID, request));
    }

    @Test
    public void testCardDetails() {
        assertNull(InosatTachoDownload.cardDetails(new byte[50]));
        byte[] card = new byte[144];
        Arrays.fill(card, (byte) ' ');
        System.arraycopy("0000000000000001".getBytes(StandardCharsets.US_ASCII), 0, card, 4, 16);
        System.arraycopy(new byte[] {0x69, 0x55, (byte) 0xB9, (byte) 0x80}, 0, card, 64, 4);
        System.arraycopy("Company".getBytes(StandardCharsets.US_ASCII), 0, card, 69, 7);
        System.arraycopy("es".getBytes(StandardCharsets.US_ASCII), 0, card, 140, 2);
        InosatTachoDownload.CardDetails details = InosatTachoDownload.cardDetails(card);
        assertEquals("0000000000000001", details.getNumber());
        assertEquals("2026-01-01", details.getExpiryDate());
        assertEquals("Company", details.getCompany());
        assertEquals("Spain", details.getCountry());
    }

    @Test
    public void testCardCompanyWithAccents() {
        assertEquals("TRA\u00c7O, LDA", company(1, 0xC7));
        assertEquals("TRA\u00c7O, LDA", company(0, 0xC7)); // unknown code page
        assertEquals("TRA\u0158O, LDA", company(2, 0xD8));
        assertEquals("TRA\u00c7O", InosatTachoServer.latin1("TRA\u00c7O"));
        assertEquals("TRA?O", InosatTachoServer.latin1("TRA\u0158O"));
        assertNull(InosatTachoServer.latin1(null));
    }

    private static String company(int codePage, int letter) {
        byte[] card = new byte[200];
        Arrays.fill(card, 69, 104, (byte) ' ');
        byte[] company = "TRA_O, LDA".getBytes(StandardCharsets.US_ASCII);
        company[3] = (byte) letter;
        System.arraycopy(company, 0, card, 69, company.length);
        card[68] = (byte) codePage;
        return InosatTachoDownload.cardDetails(card).getCompany();
    }

    @Test
    public void testConnection() throws Exception {
        EmbeddedChannel channel = new EmbeddedChannel();
        InosatTachoHandler.UnitConnection connection = new InosatTachoHandler.UnitConnection(channel);
        byte[] buffer = new byte[4];
        connection.receive(new byte[] {1, 2, 3});
        connection.receive(new byte[] {4, 5});
        assertEquals(4, connection.read(buffer));
        assertArrayEquals(new byte[] {1, 2, 3, 4}, buffer);
        assertEquals(1, connection.read(buffer));
        assertEquals(5, buffer[0]);

        connection.write(new byte[] {7});
        NetworkMessage message = channel.readOutbound();
        assertEquals(Unpooled.wrappedBuffer(new byte[] {7}), (ByteBuf) message.getMessage());

        connection.setReadTimeout(1);
        try {
            connection.read(buffer);
            throw new AssertionError();
        } catch (SocketTimeoutException e) {
            assertEquals("Unable to read data from the transport connection: Connection timed out.",
                    InosatTachoDownload.message(e));
        }
        connection.close();
        assertEquals(0, connection.read(buffer));
        assertEquals(0, connection.read(buffer));
    }

    @Test
    public void testConnectionStopsReadingWhenDownloadIsSlower() throws Exception {
        EmbeddedChannel channel = new EmbeddedChannel();
        InosatTachoHandler.UnitConnection connection = new InosatTachoHandler.UnitConnection(channel);
        int total = InosatTachoHandler.UnitConnection.HIGH_WATER_MARK + 1024;
        for (int i = 0; i < total; i += 1024) {
            assertTrue(channel.config().isAutoRead());
            connection.receive(new byte[1024]);
        }
        assertFalse(channel.config().isAutoRead());
        int read = 0;
        while (read < total) {
            read += connection.read(new byte[1024]);
        }
        assertEquals(total, read);
        assertTrue(channel.config().isAutoRead());
    }

    @Test
    public void testLongEscapeRun() {
        byte[] data = new byte[200_000];
        Arrays.fill(data, (byte) 0xFE);
        data[data.length - 1] = (byte) 0xFF;
        data[0] = 0; // an even number of escapes before the end byte
        assertEquals(data.length - 1, InosatTachoMessage.nextEnd(data, false));
        data[1] = 0; // an odd one, the end byte is data
        assertEquals(-1, InosatTachoMessage.nextEnd(data, false));
    }

    @Test
    public void testMessageWithoutEnd() {
        connect();
        input.add(message(0x54, 0x01));
        for (int i = 0; i < 100; i++) {
            input.add(new byte[1024]);
        }
        run();
        assertTrue(log.stream().anyMatch(line -> line.startsWith("final 6 0 ") && line.contains("Message too long")));
        assertEquals(35, input.size()); // the rest was not read
    }

}
