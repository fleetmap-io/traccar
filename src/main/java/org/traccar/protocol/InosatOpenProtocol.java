package org.traccar.protocol;

import org.traccar.BaseProtocol;
import org.traccar.PipelineBuilder;
import org.traccar.TrackerServer;

public class InosatOpenProtocol extends BaseProtocol {

    public InosatOpenProtocol() {
        InosatCommands.start();
        addServer(new TrackerServer(false, getName()) {
            @Override
            protected void addProtocolHandlers(PipelineBuilder pipeline) {
                pipeline.addLast(new InosatTachoTunnel());
                pipeline.addLast(new InosatOpenFrameDecoder());
                pipeline.addLast(new InosatOpenProtocolDecoder(InosatOpenProtocol.this));
            }
        });
    }

}
