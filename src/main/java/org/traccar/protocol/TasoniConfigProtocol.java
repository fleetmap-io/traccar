package org.traccar.protocol;

import org.traccar.BaseProtocol;
import org.traccar.PipelineBuilder;
import org.traccar.TrackerServer;

/**
 * Configuration reads of Tasoni units (4.x and ICP), replacing the ConfigSaver service: the unit connects here
 * after a configuration SMS, its configuration is read and saved in bo_device_details. No positions.
 */
public class TasoniConfigProtocol extends BaseProtocol {

    public TasoniConfigProtocol() {
        addServer(new TrackerServer(false, getName()) {
            @Override
            protected void addProtocolHandlers(PipelineBuilder pipeline) {
                TasoniConfigFrameDecoder frameDecoder = new TasoniConfigFrameDecoder();
                pipeline.addLast(frameDecoder);
                pipeline.addLast(new TasoniConfigSaver(frameDecoder));
            }
        });
    }

}
