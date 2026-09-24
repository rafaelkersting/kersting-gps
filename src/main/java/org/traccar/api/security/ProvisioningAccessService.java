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

import jakarta.inject.Inject;
import org.traccar.config.Config;
import org.traccar.config.Keys;
import org.traccar.model.Device;
import org.traccar.model.Permission;
import org.traccar.model.User;
import org.traccar.model.UserPermissionOverride;
import org.traccar.storage.Storage;
import org.traccar.storage.StorageException;
import org.traccar.storage.query.Columns;
import org.traccar.storage.query.Condition;
import org.traccar.storage.query.Request;

import java.util.List;

public class ProvisioningAccessService {

    public static final String CUSTOMER_REFERENCE_ATTRIBUTE = "kerstingCustomerRef";
    public static final String TRACKER_REFERENCE_ATTRIBUTE = "kerstingTrackerRef";

    private final Storage storage;
    private final PermissionsService permissionsService;
    private final AccessControlService accessControlService;
    private final Config config;

    @Inject
    public ProvisioningAccessService(
            Storage storage, PermissionsService permissionsService,
            AccessControlService accessControlService, Config config) {
        this.storage = storage;
        this.permissionsService = permissionsService;
        this.accessControlService = accessControlService;
        this.config = config;
    }

    public boolean isProvisioner(long userId) throws StorageException {
        if (userId <= 0 || permissionsService.getUser(userId).getAdministrator()) {
            return false;
        }
        AccessControlService.EffectiveAccess access = accessControlService.getEffectiveAccess(userId);
        return !access.legacy() && access.permissions().contains(AccessPermissions.PROVISIONING_MANAGE);
    }

    public void checkUserMutation(long userId, User user) throws StorageException {
        if (isProvisioner(userId)) {
            requireReference(user, CUSTOMER_REFERENCE_ATTRIBUTE);
        }
    }

    public void checkDeviceMutation(long userId, Device device) throws StorageException {
        if (isProvisioner(userId)) {
            requireReference(device, TRACKER_REFERENCE_ATTRIBUTE);
        }
    }

    public void checkPermission(long userId, Permission permission) throws StorageException {
        if (!isProvisioner(userId)) {
            return;
        }
        if (!permission.getOwnerClass().equals(User.class)
                || !permission.getPropertyClass().equals(Device.class)) {
            throw new SecurityException("Provisioner can only manage user-device permissions");
        }
        User user = storage.getObject(User.class, new Request(
                new Columns.Include("id", "attributes"),
                new Condition.Equals("id", permission.getOwnerId())));
        Device device = storage.getObject(Device.class, new Request(
                new Columns.Include("id", "attributes"),
                new Condition.Equals("id", permission.getPropertyId())));
        requireReference(user, CUSTOMER_REFERENCE_ATTRIBUTE);
        requireReference(device, TRACKER_REFERENCE_ATTRIBUTE);
    }

    public void checkTargetUser(long userId, long targetUserId) throws StorageException {
        if (!isProvisioner(userId)) {
            return;
        }
        permissionsService.checkUser(userId, targetUserId);
        User user = storage.getObject(User.class, new Request(
                new Columns.Include("id", "attributes"), new Condition.Equals("id", targetUserId)));
        requireReference(user, CUSTOMER_REFERENCE_ATTRIBUTE);
    }

    public void checkClientProfile(long userId, long profileId) throws StorageException {
        if (!isProvisioner(userId)) {
            return;
        }
        long clientProfileId = config.getLong(Keys.WEB_PROVISIONING_CLIENT_PROFILE_ID);
        if (clientProfileId <= 0 || profileId != clientProfileId) {
            throw new SecurityException("Provisioner can only use the configured client profile");
        }
    }

    public void checkClientProfileAssignment(
            long userId, long targetUserId, long profileId,
            List<UserPermissionOverride> overrides) throws StorageException {
        if (!isProvisioner(userId)) {
            return;
        }
        checkTargetUser(userId, targetUserId);
        checkClientProfile(userId, profileId);
        if (overrides != null && !overrides.isEmpty()) {
            throw new SecurityException("Provisioner cannot assign permission overrides");
        }
    }

    private void requireReference(org.traccar.model.ExtendedModel object, String key) {
        if (object == null || !(object.getAttributes().get(key) instanceof String reference)
                || reference.isBlank()) {
            throw new SecurityException("Kersting correlation is required");
        }
    }
}
