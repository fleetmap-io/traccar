package org.traccar.protocol;

import org.traccar.BaseProtocol;
import org.traccar.PipelineBuilder;
import org.traccar.TrackerServer;

/**
 * Configuration of Inosat units (4.x and ICP), replacing the TMService: the unit connects here after a configuration
 * SMS and gets the configuration saved in bo_device_details. No positions.
 */
public class InosatTmProtocol extends BaseProtocol {

    public InosatTmProtocol() {
        addServer(new TrackerServer(false, getName()) {
            @Override
            protected void addProtocolHandlers(PipelineBuilder pipeline) {
                InosatConfigFrameDecoder frameDecoder = new InosatConfigFrameDecoder();
                pipeline.addLast(frameDecoder);
                pipeline.addLast(new InosatTmHandler(frameDecoder));
            }
        });
    }

}
