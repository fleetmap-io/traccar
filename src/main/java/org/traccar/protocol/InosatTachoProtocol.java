package org.traccar.protocol;

import org.traccar.BaseProtocol;
import org.traccar.PipelineBuilder;
import org.traccar.TrackerServer;

/**
 * Remote tachograph downloads, replacing the TachoServer: {@link InosatTachoServer} launches the pending downloads
 * and the unit's connection, tunnelled by {@link InosatTachoTunnel}, arrives here. No positions.
 */
public class InosatTachoProtocol extends BaseProtocol {

    public InosatTachoProtocol() {
        addServer(new TrackerServer(false, getName()) {
            @Override
            protected void addProtocolHandlers(PipelineBuilder pipeline) {
                pipeline.addLast(new InosatTachoHandler());
            }

            @Override
            public void start() throws Exception {
                super.start();
                InosatTachoServer.start(); // not when the port could not be opened
            }
        });
    }

}
