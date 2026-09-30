package org.traccar.api.resource;

import org.junit.jupiter.api.Test;
import org.traccar.model.BaseModel;
import org.traccar.model.Device;
import org.traccar.model.Permission;
import org.traccar.model.User;
import org.traccar.storage.Storage;
import org.traccar.storage.StorageException;
import org.traccar.storage.query.Request;

import java.sql.SQLIntegrityConstraintViolationException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class UserDevicePermissionServiceTest {

    private static final Permission PERMISSION = new Permission(User.class, 7, Device.class, 11);

    @Test
    void sequentialGrantAndRevokeAreIdempotent() throws Exception {
        var storage = new ConcurrentPermissionStorage(1);

        assertTrue(UserDevicePermissionService.add(storage, PERMISSION));
        assertFalse(UserDevicePermissionService.add(storage, PERMISSION));
        assertEquals(1, storage.size());

        assertTrue(UserDevicePermissionService.remove(storage, PERMISSION));
        assertFalse(UserDevicePermissionService.remove(storage, PERMISSION));
        assertEquals(0, storage.size());
    }

    @Test
    void concurrentGrantBurstPersistsExactlyOnePermission() throws Exception {
        int requests = 10;
        var storage = new ConcurrentPermissionStorage(requests);
        try (var executor = Executors.newFixedThreadPool(requests)) {
            var tasks = new ArrayList<Callable<Boolean>>();
            for (int index = 0; index < requests; index++) {
                tasks.add(() -> UserDevicePermissionService.add(storage, PERMISSION));
            }
            var futures = executor.invokeAll(tasks);
            int created = 0;
            for (var future : futures) {
                if (future.get()) {
                    created++;
                }
            }
            assertEquals(1, created);
            assertEquals(1, storage.size());
        }
    }

    @Test
    void exactDuplicateConstraintIsReconciledOnlyWhenPermissionExists() throws Exception {
        Storage storage = mock(Storage.class);
        when(storage.getPermissions(eq(User.class), anyLong(), eq(Device.class), anyLong()))
                .thenReturn(List.of(), List.of(PERMISSION));
        doThrow(duplicate(UserDevicePermissionService.UNIQUE_CONSTRAINT))
                .when(storage).addPermission(any(Permission.class));

        assertFalse(UserDevicePermissionService.add(storage, PERMISSION));
    }

    @Test
    void exactDuplicateConstraintWithoutPermissionIsPropagated() throws Exception {
        Storage storage = mock(Storage.class);
        when(storage.getPermissions(eq(User.class), anyLong(), eq(Device.class), anyLong()))
                .thenReturn(List.of());
        doThrow(duplicate(UserDevicePermissionService.UNIQUE_CONSTRAINT))
                .when(storage).addPermission(any(Permission.class));

        assertThrows(StorageException.class, () -> UserDevicePermissionService.add(storage, PERMISSION));
    }

    @Test
    void differentUniqueConstraintIsNotTreatedAsSuccess() throws Exception {
        Storage storage = mock(Storage.class);
        when(storage.getPermissions(eq(User.class), anyLong(), eq(Device.class), anyLong()))
                .thenReturn(List.of());
        doThrow(duplicate("uk_other_constraint")).when(storage).addPermission(any(Permission.class));

        assertThrows(StorageException.class, () -> UserDevicePermissionService.add(storage, PERMISSION));
    }

    @Test
    void foreignKeyViolationIsNotTreatedAsSuccess() throws Exception {
        Storage storage = mock(Storage.class);
        when(storage.getPermissions(eq(User.class), anyLong(), eq(Device.class), anyLong()))
                .thenReturn(List.of());
        var sqlError = new SQLIntegrityConstraintViolationException(
                "Cannot add or update a child row: fk_user_device_userid", "23000", 1452);
        doThrow(new StorageException(sqlError)).when(storage).addPermission(any(Permission.class));

        assertThrows(StorageException.class, () -> UserDevicePermissionService.add(storage, PERMISSION));
    }

    private static StorageException duplicate(String constraint) {
        return new StorageException(new SQLIntegrityConstraintViolationException(
                "Duplicate entry for key '" + constraint + "'", "23000", 1062));
    }

    private static final class ConcurrentPermissionStorage extends Storage {

        private final Set<String> permissions = ConcurrentHashMap.newKeySet();
        private final int participants;
        private final CountDownLatch initialLookups;
        private final AtomicInteger lookupCount = new AtomicInteger();

        private ConcurrentPermissionStorage(int participants) {
            this.participants = participants;
            initialLookups = new CountDownLatch(participants);
        }

        int size() {
            return permissions.size();
        }

        @Override
        public List<Permission> getPermissions(
                Class<? extends BaseModel> ownerClass, long ownerId,
                Class<? extends BaseModel> propertyClass, long propertyId) throws StorageException {
            if (lookupCount.getAndIncrement() < participants) {
                initialLookups.countDown();
                try {
                    if (!initialLookups.await(5, TimeUnit.SECONDS)) {
                        throw new StorageException("Concurrent permission test timed out");
                    }
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new StorageException(error);
                }
            }
            return permissions.contains(key(ownerId, propertyId))
                    ? List.of(new Permission(ownerClass, ownerId, propertyClass, propertyId)) : List.of();
        }

        @Override
        public void addPermission(Permission permission) throws StorageException {
            if (!permissions.add(key(permission.getOwnerId(), permission.getPropertyId()))) {
                throw duplicate(UserDevicePermissionService.UNIQUE_CONSTRAINT);
            }
        }

        @Override
        public void removePermission(Permission permission) {
            permissions.remove(key(permission.getOwnerId(), permission.getPropertyId()));
        }

        private String key(long userId, long deviceId) {
            return userId + ":" + deviceId;
        }

        @Override
        public <T> List<T> getObjects(Class<T> clazz, Request request) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <T> Stream<T> getObjectsStream(Class<T> clazz, Request request) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <T> long addObject(T entity, Request request) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <T> void updateObject(T entity, Request request) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void removeObject(Class<?> clazz, Request request) {
            throw new UnsupportedOperationException();
        }
    }
}
