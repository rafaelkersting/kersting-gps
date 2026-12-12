package org.traccar.api.resource;

import jakarta.ws.rs.ForbiddenException;
import org.junit.jupiter.api.Test;
import org.traccar.api.ResourceErrorHandler;
import org.traccar.api.security.AccessControlService;
import org.traccar.api.security.AccessPermissions;
import org.traccar.api.security.PermissionsService;
import org.traccar.model.AccessProfile;
import org.traccar.storage.Storage;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class AccessProfileResponseTest {

    private static final long USER_ID = 123;

    private static final class Fixture extends AccessResource {

        private final PermissionsService nativePermissions = mock(PermissionsService.class);
        private final AccessControlService rolePermissions = mock(AccessControlService.class);
        private final Storage database = mock(Storage.class);

        Fixture() {
            permissionsService = nativePermissions;
            accessControlService = rolePermissions;
            storage = database;
        }

        @Override
        protected long getUserId() {
            return USER_ID;
        }
    }

    @Test
    void ordinaryClientReceivesForbiddenWithoutDetails() throws Exception {
        var fixture = new Fixture();
        doThrow(new SecurityException("internal access policy")).when(fixture.nativePermissions).checkAdmin(USER_ID);

        assertForbiddenWithoutDetails(assertThrows(ForbiddenException.class, fixture::getProfiles));
        assertForbiddenWithoutDetails(assertThrows(ForbiddenException.class, fixture::getCatalog));
        verifyNoInteractions(fixture.database, fixture.rolePermissions);
    }

    @Test
    void administratorStillNeedsTheProfilePermission() throws Exception {
        var fixture = new Fixture();
        doThrow(new ForbiddenException("internal access policy")).when(fixture.rolePermissions)
                .checkPermission(USER_ID, AccessPermissions.ACCESS_PROFILE_VIEW);

        assertForbiddenWithoutDetails(assertThrows(ForbiddenException.class, fixture::getProfiles));
        verifyNoInteractions(fixture.database);
    }

    @Test
    void profileWritesRequireAdministratorWithoutExposingThePolicyException() throws Exception {
        var fixture = new Fixture();
        doThrow(new SecurityException("internal access policy")).when(fixture.nativePermissions).checkAdmin(USER_ID);

        assertForbiddenWithoutDetails(assertThrows(ForbiddenException.class, () -> fixture.addProfile(null)));
        assertForbiddenWithoutDetails(assertThrows(ForbiddenException.class, () -> fixture.updateProfile(1, null)));
        verifyNoInteractions(fixture.database, fixture.rolePermissions);
    }

    @Test
    void authorizedAdministratorCanReadProfiles() throws Exception {
        var fixture = new Fixture();
        var profiles = List.of(new AccessProfile());
        when(fixture.database.getObjects(eq(AccessProfile.class), any())).thenReturn(profiles);

        assertEquals(profiles, fixture.getProfiles());
    }

    private void assertForbiddenWithoutDetails(ForbiddenException exception) {
        try (var response = new ResourceErrorHandler().toResponse(exception)) {
            assertEquals(403, response.getStatus());
            assertFalse(response.hasEntity());
        }
    }

}
