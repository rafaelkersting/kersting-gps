package org.traccar.api.resource;

import jakarta.ws.rs.ForbiddenException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.traccar.api.ResourceErrorHandler;
import org.traccar.api.security.AccessControlService;
import org.traccar.api.security.AccessPermissions;
import org.traccar.api.security.PermissionsService;
import org.traccar.model.Device;
import org.traccar.model.Geofence;
import org.traccar.model.User;
import org.traccar.storage.Storage;
import org.traccar.storage.query.Condition;
import org.traccar.storage.query.Request;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

public class GeofenceDeviceScopeTest {

    private static final long USER_ID = 11;
    private static final long GEOFENCE_ID = 23;

    private static final class Fixture extends GeofenceResource {

        private final Storage database = mock(Storage.class);
        private final PermissionsService nativePermissions = mock(PermissionsService.class);
        private final AccessControlService rolePermissions = mock(AccessControlService.class);

        Fixture() {
            storage = database;
            permissionsService = nativePermissions;
            accessControlService = rolePermissions;
        }

        @Override
        protected long getUserId() {
            return USER_ID;
        }
    }

    @Test
    void linkedDevicesRequireUserMembershipAndADirectGeofenceLink() throws Exception {
        var resource = new Fixture();
        resource.getLinkedDevices(GEOFENCE_ID);

        verify(resource.rolePermissions).checkPermission(USER_ID, AccessPermissions.GEOFENCE_VIEW);
        verify(resource.rolePermissions).checkPermission(USER_ID, AccessPermissions.DEVICE_VIEW);
        verify(resource.nativePermissions).checkPermission(Geofence.class, USER_ID, GEOFENCE_ID);
        var query = ArgumentCaptor.forClass(Request.class);
        verify(resource.database).getObjects(eq(Device.class), query.capture());
        var condition = (Condition.And) query.getValue().getCondition();
        var member = (Condition.Permission) condition.getFirst();
        assertEquals(User.class, member.getOwnerClass());
        assertEquals(USER_ID, member.getOwnerId());
        assertEquals(Device.class, member.getPropertyClass());
        var link = (Condition.Permission) condition.getSecond();
        assertEquals(Device.class, link.getOwnerClass());
        assertEquals(Geofence.class, link.getPropertyClass());
        assertEquals(GEOFENCE_ID, link.getPropertyId());
        assertFalse(link.getIncludeGroups());
    }

    @Test
    void missingDeviceViewDeniesBeforeQueryingLinks() throws Exception {
        var resource = new Fixture();
        doThrow(new ForbiddenException()).when(resource.rolePermissions)
                .checkPermission(USER_ID, AccessPermissions.DEVICE_VIEW);

        assertThrows(ForbiddenException.class, () -> resource.getLinkedDevices(GEOFENCE_ID));
        verifyNoInteractions(resource.database);
    }

    @Test
    void geofenceOutsideUserScopeDeniesBeforeQueryingLinks() throws Exception {
        var resource = new Fixture();
        doThrow(new SecurityException("internal access policy")).when(resource.nativePermissions)
                .checkPermission(Geofence.class, USER_ID, GEOFENCE_ID);

        var denial = assertThrows(ForbiddenException.class, () -> resource.getLinkedDevices(GEOFENCE_ID));
        try (var response = new ResourceErrorHandler().toResponse(denial)) {
            assertEquals(403, response.getStatus());
            assertFalse(response.hasEntity());
        }
        verifyNoInteractions(resource.database);
    }
}
