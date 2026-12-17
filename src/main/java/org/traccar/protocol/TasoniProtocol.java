package org.traccar.protocol;

import org.traccar.BaseProtocol;
import org.traccar.PipelineBuilder;
import org.traccar.TrackerServer;

public class TasoniProtocol extends BaseProtocol {

    public TasoniProtocol() {
        TasoniCommands.start();
        addServer(new TrackerServer(false, getName()) {
            @Override
            protected void addProtocolHandlers(PipelineBuilder pipeline) {
                pipeline.addLast(new TasoniTachoHandler());
                pipeline.addLast(new TasoniFrameDecoder());
                pipeline.addLast(new TasoniProtocolDecoder(TasoniProtocol.this));
            }

            @Override
            public void start() throws Exception {
                super.start();
                TasoniTachoServer.start();
            }
        });
    }

}
