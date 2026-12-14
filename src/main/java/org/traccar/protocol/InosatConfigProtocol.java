package org.traccar.protocol;

import org.traccar.BaseProtocol;
import org.traccar.PipelineBuilder;
import org.traccar.TrackerServer;

/**
 * Configuration reads of Inosat units (4.x and ICP), replacing the ConfigSaver service: the unit connects here
 * after a configuration SMS, its configuration is read and saved in bo_device_details. No positions.
 */
public class InosatConfigProtocol extends BaseProtocol {

    public InosatConfigProtocol() {
        addServer(new TrackerServer(false, getName()) {
            @Override
            protected void addProtocolHandlers(PipelineBuilder pipeline) {
                InosatConfigFrameDecoder frameDecoder = new InosatConfigFrameDecoder();
                pipeline.addLast(frameDecoder);
                pipeline.addLast(new InosatConfigSaver(frameDecoder));
            }
        });
    }

}
