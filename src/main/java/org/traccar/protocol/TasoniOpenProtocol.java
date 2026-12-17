package org.traccar.protocol;

import org.traccar.BaseProtocol;
import org.traccar.PipelineBuilder;
import org.traccar.TrackerServer;

public class TasoniOpenProtocol extends BaseProtocol {

    public TasoniOpenProtocol() {
        TasoniCommands.start();
        addServer(new TrackerServer(false, getName()) {
            @Override
            protected void addProtocolHandlers(PipelineBuilder pipeline) {
                pipeline.addLast(new TasoniTachoHandler());
                pipeline.addLast(new TasoniOpenFrameDecoder());
                pipeline.addLast(new TasoniOpenProtocolDecoder(TasoniOpenProtocol.this));
            }

            @Override
            public void start() throws Exception {
                super.start();
                TasoniTachoServer.start();
            }
        });
    }

}
