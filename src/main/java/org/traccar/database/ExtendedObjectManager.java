/*
 * Copyright 2017 - 2020 Anton Tananaev (anton@traccar.org)
 * Copyright 2017 Andrey Kunitsyn (andrey@traccar.org)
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
package org.traccar.database;

import java.sql.SQLException;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traccar.Context;
import org.traccar.model.Device;
import org.traccar.model.Group;
import org.traccar.model.Permission;
import org.traccar.model.BaseModel;

public abstract class ExtendedObjectManager<T extends BaseModel> extends SimpleObjectManager<T> {

    private static final Logger LOGGER = LoggerFactory.getLogger(ExtendedObjectManager.class);

    private final Map<Long, Set<Long>> deviceItems = new ConcurrentHashMap<>();
    private final Map<Long, Set<Long>> deviceItemsWithGroups = new ConcurrentHashMap<>();
    private final Map<Long, Set<Long>> groupItems = new ConcurrentHashMap<>();

    // a full refresh reads the database before taking the write lock, links added meanwhile must wait for it
    private final Object refreshMonitor = new Object();

    protected ExtendedObjectManager(DataManager dataManager, Class<T> baseClass) {
        super(dataManager, baseClass);
        refreshExtendedPermissions();
    }

    public final Set<Long> getGroupItems(long groupId) {
        try {
            readLock();
            Set<Long> result = groupItems.get(groupId);
            if (result != null) {
                return new HashSet<>(result);
            } else {
                return new HashSet<>();
            }
        } finally {
            readUnlock();
        }
    }

    public final Set<Long> getDeviceItems(long deviceId) {
        try {
            readLock();
            Set<Long> result = deviceItems.get(deviceId);
            if (result != null) {
                return new HashSet<>(result);
            } else {
                return new HashSet<>();
            }
        } finally {
            readUnlock();
        }
    }

    public Set<Long> getAllDeviceItems(long deviceId) {
        try {
            readLock();
            Set<Long> result = deviceItemsWithGroups.get(deviceId);
            if (result != null) {
                return new HashSet<>(result);
            } else {
                return new HashSet<>();
            }
        } finally {
            readUnlock();
        }
    }

    public final Set<Long> getItemDevices(long itemId) {
        try {
            readLock();
            Set<Long> result = new HashSet<>();
            for (Map.Entry<Long, Set<Long>> entry : deviceItemsWithGroups.entrySet()) {
                if (entry.getValue().contains(itemId)) {
                    result.add(entry.getKey());
                }
            }
            return result;
        } finally {
            readUnlock();
        }
    }

    @Override
    public void removeItem(long itemId) throws SQLException {
        super.removeItem(itemId);
        refreshExtendedPermissions();
    }

    /**
     * Adds new device or group links to the cache without reading all the links from the database again.
     * Returns the devices that got new items.
     */
    protected final Set<Long> addExtendedPermissions(List<Permission> permissions) {
        synchronized (refreshMonitor) {
            Map<Long, Set<Long>> groupDevices = new HashMap<>();
            for (Permission permission : permissions) {
                if (permission.getOwnerClass().equals(Group.class)) {
                    groupDevices.put(permission.getOwnerId(), new HashSet<>());
                }
            }
            if (!groupDevices.isEmpty()) {
                for (Device device : Context.getDeviceManager().getAllDevices()) {
                    long groupId = device.getGroupId();
                    while (groupId > 0) {
                        if (groupDevices.containsKey(groupId)) {
                            groupDevices.get(groupId).add(device.getId());
                        }
                        Group group = Context.getGroupsManager().getById(groupId);
                        groupId = group != null ? group.getGroupId() : 0;
                    }
                }
            }

            Set<Long> changedDevices = new HashSet<>();
            try {
                writeLock();
                for (Permission permission : permissions) {
                    long ownerId = permission.getOwnerId();
                    boolean group = permission.getOwnerClass().equals(Group.class);
                    (group ? groupItems : deviceItems)
                            .computeIfAbsent(ownerId, key -> new HashSet<>())
                            .add(permission.getPropertyId());
                    Set<Long> devices = group ? groupDevices.get(ownerId) : Collections.singleton(ownerId);
                    for (long deviceId : devices) {
                        deviceItemsWithGroups
                                .computeIfAbsent(deviceId, key -> new HashSet<>())
                                .add(permission.getPropertyId());
                    }
                    changedDevices.addAll(devices);
                }
            } finally {
                writeUnlock();
            }
            return changedDevices;
        }
    }

    public void refreshExtendedPermissions() {
        synchronized (refreshMonitor) {
            reloadExtendedPermissions();
        }
    }

    private void reloadExtendedPermissions() {
        if (getDataManager() != null) {
            try {
                Collection<Permission> databaseGroupPermissions =
                        getDataManager().getPermissions(Group.class, getBaseClass());

                Collection<Permission> databaseDevicePermissions =
                        getDataManager().getPermissions(Device.class, getBaseClass());

                writeLock();

                groupItems.clear();
                deviceItems.clear();
                deviceItemsWithGroups.clear();

                for (Permission groupPermission : databaseGroupPermissions) {
                    groupItems
                            .computeIfAbsent(groupPermission.getOwnerId(), key -> new HashSet<>())
                            .add(groupPermission.getPropertyId());
                }

                for (Permission devicePermission : databaseDevicePermissions) {
                    deviceItems
                            .computeIfAbsent(devicePermission.getOwnerId(), key -> new HashSet<>())
                            .add(devicePermission.getPropertyId());
                    deviceItemsWithGroups
                            .computeIfAbsent(devicePermission.getOwnerId(), key -> new HashSet<>())
                            .add(devicePermission.getPropertyId());
                }

                for (Device device : Context.getDeviceManager().getAllDevices()) {
                    long groupId = device.getGroupId();
                    while (groupId > 0) {
                        deviceItemsWithGroups
                                .computeIfAbsent(device.getId(), key -> new HashSet<>())
                                .addAll(groupItems.getOrDefault(groupId, new HashSet<>()));
                        Group group = Context.getGroupsManager().getById(groupId);
                        groupId = group != null ? group.getGroupId() : 0;
                    }
                }

            } catch (SQLException | ClassNotFoundException error) {
                LOGGER.warn("Refresh permissions error", error);
            } finally {
                writeUnlock();
            }
        }
    }
}
