package org.traccar.database;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.traccar.Context;
import org.traccar.config.Config;
import org.traccar.model.BaseModel;
import org.traccar.model.Device;
import org.traccar.model.Geofence;
import org.traccar.model.Group;
import org.traccar.model.Permission;
import org.traccar.model.Position;
import org.traccar.model.User;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class GeofencePermissionsTest {

    private static final String[] CONTEXT_FIELDS = {
        "config", "identityManager", "deviceManager", "groupsManager", "geofenceManager"};

    private static class MemoryDataManager extends DataManager {

        private final List<BaseModel> objects = new ArrayList<>();
        private final List<Permission> links = new ArrayList<>();
        private int linkReads;

        MemoryDataManager(Config config) throws Exception {
            super(config);
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T extends BaseModel> Collection<T> getObjects(Class<T> clazz) {
            List<T> result = new ArrayList<>();
            for (BaseModel object : objects) {
                if (object.getClass().equals(clazz)) {
                    result.add((T) object);
                }
            }
            return result;
        }

        @Override
        public Collection<Permission> getPermissions(
                Class<? extends BaseModel> owner, Class<? extends BaseModel> property) {
            linkReads += 1;
            List<Permission> result = new ArrayList<>();
            for (Permission link : links) {
                if (link.getOwnerClass().equals(owner) && link.getPropertyClass().equals(property)) {
                    result.add(link);
                }
            }
            return result;
        }

        @Override
        public Collection<Position> getLatestPositions() {
            Position position = new Position();
            position.setDeviceId(13);
            position.setLatitude(10);
            position.setLongitude(20);
            return Collections.singletonList(position);
        }
    }

    private final Object[] savedContext = new Object[CONTEXT_FIELDS.length];
    private MemoryDataManager dataManager;
    private GeofenceManager geofenceManager;

    private static Field contextField(String name) throws Exception {
        Field field = Context.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Permission link(String owner, long ownerId, long geofenceId) throws Exception {
        LinkedHashMap<String, Long> map = new LinkedHashMap<>();
        map.put(owner, ownerId);
        map.put("geofenceId", geofenceId);
        return new Permission(map);
    }

    private void addGroup(long id, long parentId) {
        Group group = new Group();
        group.setId(id);
        group.setGroupId(parentId);
        dataManager.objects.add(group);
    }

    private void addDevice(long id, long groupId) {
        Device device = new Device();
        device.setId(id);
        device.setUniqueId(String.valueOf(id));
        device.setGroupId(groupId);
        dataManager.objects.add(device);
    }

    private void addGeofence(long id) throws Exception {
        Geofence geofence = new Geofence();
        geofence.setId(id);
        geofence.setArea("CIRCLE (10 20, 1000)");
        dataManager.objects.add(geofence);
    }

    @Before
    public void before() throws Exception {
        for (int i = 0; i < CONTEXT_FIELDS.length; i++) {
            savedContext[i] = contextField(CONTEXT_FIELDS[i]).get(null);
        }

        Config config = new Config();
        config.setString("database.driver", "org.h2.Driver");
        config.setString("database.url", "jdbc:h2:mem:");
        config.setString("database.user", "sa");
        contextField("config").set(null, config);
        dataManager = new MemoryDataManager(config);

        // 1 <- 2 <- 3, and 4 on its own
        addGroup(1, 0);
        addGroup(2, 1);
        addGroup(3, 2);
        addGroup(4, 0);
        addDevice(11, 1);
        addDevice(13, 3);
        addDevice(14, 4);
        addDevice(15, 0);
        for (long id = 100; id < 105; id++) {
            addGeofence(id);
        }
        dataManager.links.add(link("groupId", 1, 100));
        dataManager.links.add(link("deviceId", 14, 100));
        dataManager.links.add(link("userId", 7, 100));

        contextField("groupsManager").set(null, new GroupsManager(dataManager));
        Context.setDeviceManager(new DeviceManager(dataManager));
        geofenceManager = new GeofenceManager(dataManager);
    }

    @After
    public void after() throws Exception {
        for (int i = 0; i < CONTEXT_FIELDS.length; i++) {
            contextField(CONTEXT_FIELDS[i]).set(null, savedContext[i]);
        }
        ((HikariDataSource) dataManager.getDataSource()).close();
    }

    private String state() {
        StringBuilder result = new StringBuilder();
        for (long id : new long[] {1, 2, 3, 4}) {
            result.append("group ").append(id).append(geofenceManager.getGroupItems(id)).append('\n');
        }
        for (long id : new long[] {11, 13, 14, 15}) {
            result.append("device ").append(id).append(geofenceManager.getDeviceItems(id))
                    .append(geofenceManager.getAllDeviceItems(id))
                    .append(new HashSet<>(Context.getDeviceManager().getById(id).getGeofenceIds())).append('\n');
        }
        for (long id : new long[] {7, 8}) {
            result.append("user ").append(id).append(geofenceManager.getUserItems(id)).append('\n');
        }
        return result.toString();
    }

    private void addLinks(Permission... links) {
        dataManager.links.addAll(Arrays.asList(links));
        int linkReads = dataManager.linkReads;
        geofenceManager.addPermissions(Arrays.asList(links));
        assertEquals("links must not be read again", linkReads, dataManager.linkReads);
    }

    private static Set<Long> ids(Long... ids) {
        return new HashSet<>(Arrays.asList(ids));
    }

    @Test
    public void testAddedLinksMatchFullRefresh() throws Exception {
        addLinks(link("groupId", 2, 101));
        addLinks(link("groupId", 1, 102), link("groupId", 4, 102), link("groupId", 1, 103));
        addLinks(link("deviceId", 15, 104), link("deviceId", 13, 104));
        addLinks(link("userId", 7, 101), link("userId", 8, 101));

        assertEquals(ids(100L, 102L, 103L), geofenceManager.getAllDeviceItems(11));
        assertEquals(ids(100L, 101L, 102L, 103L, 104L), geofenceManager.getAllDeviceItems(13));
        assertEquals(ids(100L, 102L), geofenceManager.getAllDeviceItems(14));
        assertEquals(ids(100L, 101L), geofenceManager.getUserItems(7));
        assertTrue(Context.getDeviceManager().getById(13).getGeofenceIds().contains(101L));

        String incremental = state();
        geofenceManager.refreshItems();
        geofenceManager.refreshExtendedPermissions();
        assertEquals(state(), incremental);
    }

    @Test
    public void testGroupWithoutDevices() throws Exception {
        addGroup(5, 0);
        addLinks(link("groupId", 5, 101));
        assertEquals(ids(101L), geofenceManager.getGroupItems(5));
        assertEquals(ids(100L), geofenceManager.getAllDeviceItems(11));
    }

}
