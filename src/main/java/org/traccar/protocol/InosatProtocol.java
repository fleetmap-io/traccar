package org.traccar.protocol;

import org.traccar.BaseProtocol;
import org.traccar.PipelineBuilder;
import org.traccar.TrackerServer;

public class InosatProtocol extends BaseProtocol {

    public InosatProtocol() {
        InosatCommands.start();
        addServer(new TrackerServer(false, getName()) {
            @Override
            protected void addProtocolHandlers(PipelineBuilder pipeline) {
                pipeline.addLast(new InosatTachoHandler());
                pipeline.addLast(new InosatFrameDecoder());
                pipeline.addLast(new InosatProtocolDecoder(InosatProtocol.this));
            }

            @Override
            public void start() throws Exception {
                super.start();
                InosatTachoServer.start();
            }
        });
    }

}
