/*
 * Copyright 2016 - 2017 Anton Tananaev (anton@traccar.org)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.traccar.helper;

import org.traccar.Context;
import org.traccar.model.CellTower;

/**
 * Cell towers with the country and network codes from the configuration. Kept out of {@link CellTower},
 * which lives in the reports-core module and has no access to the configuration.
 */
public final class CellTowerUtil {

    private CellTowerUtil() {
    }

    public static CellTower fromLacCid(int lac, long cid) {
        return CellTower.from(
                Context.getConfig().getInteger("geolocation.mcc"),
                Context.getConfig().getInteger("geolocation.mnc"), lac, cid);
    }

    public static CellTower fromCidLac(long cid, int lac) {
        return fromLacCid(lac, cid);
    }

}
