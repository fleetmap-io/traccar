package org.traccar.protocol;

import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.string.StringEncoder;
import org.junit.Test;
import org.traccar.NetworkMessage;
import org.traccar.ProtocolTest;
import org.traccar.model.Command;

import static org.junit.Assert.assertEquals;

public class StartekProtocolEncoderTest extends ProtocolTest {

    @Test
    public void testSendCustomCommand() {
        StartekProtocol protocol = new StartekProtocol();
        EmbeddedChannel channel = new EmbeddedChannel(new StringEncoder(), new StartekProtocolEncoder(protocol));
        try {
            Command command = new Command();
            command.setDeviceId(1);
            command.setType(Command.TYPE_CUSTOM);
            command.set(Command.KEY_DATA, "900,1,1");

            protocol.sendDataCommand(channel, null, command);

            NetworkMessage message = channel.readOutbound();
            assertEquals("$$:24,123456789012345,900,1,19F\r\n", message.getMessage());
        } finally {
            channel.finishAndReleaseAll();
        }
    }

    @Test
    public void testEncodeEngineStop() throws Exception {

        StartekProtocolEncoder encoder = new StartekProtocolEncoder(null);

        Command command = new Command();
        command.setDeviceId(1);
        command.setType(Command.TYPE_ENGINE_STOP);

        assertEquals("$$:24,123456789012345,900,1,19F\r\n", encoder.encodeCommand(null, command));

    }

}
