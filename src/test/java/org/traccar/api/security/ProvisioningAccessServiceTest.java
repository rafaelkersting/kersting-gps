/*
 * Copyright 2026 Rafael Malheiros Kersting
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package org.traccar.api.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.traccar.config.Config;
import org.traccar.config.Keys;
import org.traccar.model.Device;
import org.traccar.model.Group;
import org.traccar.model.Permission;
import org.traccar.model.User;
import org.traccar.model.UserPermissionOverride;
import org.traccar.storage.Storage;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class ProvisioningAccessServiceTest {

    private static final long PROVISIONER_ID = 10;
    private static final long USER_ID = 20;
    private static final long DEVICE_ID = 30;
    private static final long CLIENT_PROFILE_ID = 40;

    private Storage storage;
    private PermissionsService permissionsService;
    private AccessControlService accessControlService;
    private Config config;
    private ProvisioningAccessService service;

    @BeforeEach
    public void setUp() throws Exception {
        storage = mock(Storage.class);
        permissionsService = mock(PermissionsService.class);
        accessControlService = mock(AccessControlService.class);
        config = new Config();
        config.setString(Keys.WEB_PROVISIONING_CLIENT_PROFILE_ID, String.valueOf(CLIENT_PROFILE_ID));

        User provisioner = new User();
        provisioner.setId(PROVISIONER_ID);
        when(permissionsService.getUser(PROVISIONER_ID)).thenReturn(provisioner);
        when(accessControlService.getEffectiveAccess(PROVISIONER_ID)).thenReturn(new AccessControlService.EffectiveAccess(
                1, "Provisionador Kersting", Set.of(AccessPermissions.PROVISIONING_MANAGE),
                Set.of(AccessPermissions.PROVISIONING_MANAGE), Set.of(), Set.of(), false));
        service = new ProvisioningAccessService(storage, permissionsService, accessControlService, config);
    }

    @Test
    public void testRecognizesOnlyExplicitNonLegacyProvisioner() throws Exception {
        assertTrue(service.isProvisioner(PROVISIONER_ID));
        when(accessControlService.getEffectiveAccess(PROVISIONER_ID)).thenReturn(new AccessControlService.EffectiveAccess(
                0, null, Set.of(), Set.of(), Set.of(), Set.of(), true));
        assertFalse(service.isProvisioner(PROVISIONER_ID));
    }

    @Test
    public void testRequiresKerstingReferencesForMutations() {
        User user = new User();
        Device device = new Device();
        assertThrows(SecurityException.class, () -> service.checkUserMutation(PROVISIONER_ID, user));
        assertThrows(SecurityException.class, () -> service.checkDeviceMutation(PROVISIONER_ID, device));

        user.getAttributes().put(ProvisioningAccessService.CUSTOMER_REFERENCE_ATTRIBUTE, "customer-ref");
        device.getAttributes().put(ProvisioningAccessService.TRACKER_REFERENCE_ATTRIBUTE, "tracker-ref");
        assertDoesNotThrow(() -> service.checkUserMutation(PROVISIONER_ID, user));
        assertDoesNotThrow(() -> service.checkDeviceMutation(PROVISIONER_ID, device));
    }

    @Test
    public void testAllowsOnlyCorrelatedUserDevicePermissions() throws Exception {
        User user = new User();
        user.setId(USER_ID);
        user.getAttributes().put(ProvisioningAccessService.CUSTOMER_REFERENCE_ATTRIBUTE, "customer-ref");
        Device device = new Device();
        device.setId(DEVICE_ID);
        device.getAttributes().put(ProvisioningAccessService.TRACKER_REFERENCE_ATTRIBUTE, "tracker-ref");
        when(storage.getObject(eq(User.class), any())).thenReturn(user);
        when(storage.getObject(eq(Device.class), any())).thenReturn(device);

        assertDoesNotThrow(() -> service.checkPermission(
                PROVISIONER_ID, new Permission(User.class, USER_ID, Device.class, DEVICE_ID)));
        assertThrows(SecurityException.class, () -> service.checkPermission(
                PROVISIONER_ID, new Permission(User.class, USER_ID, Group.class, 50)));

        device.getAttributes().put(ProvisioningAccessService.TRACKER_REFERENCE_ATTRIBUTE, "");
        assertThrows(SecurityException.class, () -> service.checkPermission(
                PROVISIONER_ID, new Permission(User.class, USER_ID, Device.class, DEVICE_ID)));
    }

    @Test
    public void testAllowsOnlyConfiguredClientProfileWithoutOverrides() throws Exception {
        User user = new User();
        user.setId(USER_ID);
        user.getAttributes().put(ProvisioningAccessService.CUSTOMER_REFERENCE_ATTRIBUTE, "customer-ref");
        when(storage.getObject(eq(User.class), any())).thenReturn(user);

        assertDoesNotThrow(() -> service.checkClientProfileAssignment(
                PROVISIONER_ID, USER_ID, CLIENT_PROFILE_ID, List.of()));
        assertThrows(SecurityException.class, () -> service.checkClientProfileAssignment(
                PROVISIONER_ID, USER_ID, CLIENT_PROFILE_ID + 1, List.of()));

        UserPermissionOverride override = new UserPermissionOverride();
        override.setPermissionKey(AccessPermissions.SERVER_MANAGE);
        override.setEffect(UserPermissionOverride.EFFECT_ALLOW);
        assertThrows(SecurityException.class, () -> service.checkClientProfileAssignment(
                PROVISIONER_ID, USER_ID, CLIENT_PROFILE_ID, List.of(override)));
    }
}
