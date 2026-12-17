package org.traccar.protocol;

import org.traccar.BaseProtocol;
import org.traccar.PipelineBuilder;
import org.traccar.TrackerServer;

/**
 * Configuration of Tasoni units (4.x and ICP), replacing the TMService: the unit connects here after a configuration
 * SMS and gets the configuration saved in bo_device_details. No positions.
 */
public class TasoniTmProtocol extends BaseProtocol {

    public TasoniTmProtocol() {
        addServer(new TrackerServer(false, getName()) {
            @Override
            protected void addProtocolHandlers(PipelineBuilder pipeline) {
                TasoniConfigFrameDecoder frameDecoder = new TasoniConfigFrameDecoder();
                pipeline.addLast(frameDecoder);
                pipeline.addLast(new TasoniTmHandler(frameDecoder));
            }
        });
    }

}
