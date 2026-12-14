package org.traccar.storage;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.traccar.config.Config;
import org.traccar.model.AccessProfile;
import org.traccar.model.AccessProfilePermission;
import org.traccar.storage.query.Columns;
import org.traccar.storage.query.Condition;
import org.traccar.storage.query.Request;

import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AccessProfileStorageTest {

    @Test
    void preservesProfileAndPermissionsIfAWriteFails() throws Exception {
        JdbcDataSource source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:accessprofile;DB_CLOSE_DELAY=-1");
        try (var connection = source.getConnection(); var setup = connection.createStatement()) {
            setup.execute("CREATE TABLE tc_access_profiles (id BIGINT PRIMARY KEY,"
                    + " name VARCHAR(64), description VARCHAR(64), disabled BOOLEAN)");
            setup.execute("CREATE TABLE tc_access_profile_permissions (profileid BIGINT,"
                    + " permissionkey VARCHAR(64), PRIMARY KEY (profileid, permissionkey))");
            setup.execute("INSERT INTO tc_access_profiles VALUES (1, 'Original', 'Original description', FALSE)");
        }

        Storage storage = new DatabaseStorage(new Config(), source, new ObjectMapper());
        AccessProfile profile = new AccessProfile();
        profile.setId(1);
        profile.setName("Updated");
        profile.setDescription("Updated description");
        Set<String> valid = Set.of("preference.view", "device.view");
        storage.updateAccessProfile(profile, valid);

        profile.setName("Failed update");
        profile.setDisabled(true);
        assertThrows(StorageException.class,
                () -> storage.updateAccessProfile(profile, Set.of("preference.edit", "x".repeat(65))));

        AccessProfile saved = storage.getObject(AccessProfile.class,
                new Request(new Columns.All(), new Condition.Equals("id", 1)));
        assertEquals("Updated", saved.getName());
        assertEquals("Updated description", saved.getDescription());
        assertFalse(saved.getDisabled());
        assertEquals(valid, storage.getObjects(AccessProfilePermission.class,
                new Request(new Columns.All(), new Condition.Equals("profileId", 1))).stream()
                .map(AccessProfilePermission::getPermissionKey).collect(Collectors.toSet()));
    }
}
