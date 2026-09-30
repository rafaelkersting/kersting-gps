/*
 * Copyright 2026 Rafael Malheiros Kersting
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
package org.traccar.api.resource;

import org.traccar.model.Device;
import org.traccar.model.Permission;
import org.traccar.model.User;
import org.traccar.storage.Storage;
import org.traccar.storage.StorageException;

import java.sql.SQLException;

final class UserDevicePermissionService {

    static final String UNIQUE_CONSTRAINT = "uk_user_device_userid_deviceid";

    private UserDevicePermissionService() {
    }

    static boolean add(Storage storage, Permission permission) throws StorageException {
        if (!isUserDevice(permission)) {
            storage.addPermission(permission);
            return true;
        }
        if (permissionCount(storage, permission) == 1) {
            return false;
        }
        try {
            storage.addPermission(permission);
            return true;
        } catch (StorageException error) {
            if (isExpectedDuplicate(error) && permissionCount(storage, permission) == 1) {
                return false;
            }
            throw error;
        }
    }

    static boolean remove(Storage storage, Permission permission) throws StorageException {
        if (!isUserDevice(permission)) {
            storage.removePermission(permission);
            return true;
        }
        if (permissionCount(storage, permission) == 0) {
            return false;
        }
        storage.removePermission(permission);
        return true;
    }

    private static int permissionCount(Storage storage, Permission permission) throws StorageException {
        int count = storage.getPermissions(
                permission.getOwnerClass(), permission.getOwnerId(),
                permission.getPropertyClass(), permission.getPropertyId()).size();
        if (count > 1) {
            throw new StorageException("Multiple user-device permissions found for the same pair");
        }
        return count;
    }

    private static boolean isUserDevice(Permission permission) {
        return permission.getOwnerClass().equals(User.class)
                && permission.getPropertyClass().equals(Device.class);
    }

    static boolean isExpectedDuplicate(StorageException error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof SQLException sqlError
                    && "23000".equals(sqlError.getSQLState())
                    && sqlError.getErrorCode() == 1062
                    && sqlError.getMessage() != null
                    && sqlError.getMessage().contains(UNIQUE_CONSTRAINT)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
