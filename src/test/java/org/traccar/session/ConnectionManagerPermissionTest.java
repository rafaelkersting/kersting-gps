package org.traccar.session;

import org.junit.jupiter.api.Test;
import org.traccar.broadcast.BroadcastService;
import org.traccar.config.Config;
import org.traccar.model.Device;
import org.traccar.model.Event;
import org.traccar.model.Group;
import org.traccar.model.Position;
import org.traccar.model.User;
import org.traccar.storage.Storage;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConnectionManagerPermissionTest {

    @Test
    void openListenersFollowDeviceGrantsAndRevocationsIndependently() throws Exception {
        long deviceId = 50;
        long firstUser = 10;
        long secondUser = 20;
        Device device = new Device();
        device.setId(deviceId);
        Storage storage = mock(Storage.class);
        when(storage.getObjects(eq(Device.class), any())).thenReturn(List.of(device), List.of());
        var manager = new ConnectionManager(mock(Config.class), null, storage, null,
                mock(BroadcastService.class), null);
        var firstListener = mock(ConnectionManager.UpdateListener.class);
        var secondListener = mock(ConnectionManager.UpdateListener.class);
        manager.addListener(firstUser, firstListener);
        manager.addListener(secondUser, secondListener);

        Position beforeGrant = position(deviceId);
        manager.updatePosition(false, beforeGrant);
        verify(firstListener).onUpdatePosition(beforeGrant);
        verify(secondListener, never()).onUpdatePosition(beforeGrant);

        manager.invalidatePermission(true, User.class, secondUser, Device.class, deviceId, true);
        Position whileShared = position(deviceId);
        manager.updatePosition(false, whileShared);
        verify(firstListener).onUpdatePosition(whileShared);
        verify(secondListener).onUpdatePosition(whileShared);

        manager.invalidatePermission(true, User.class, firstUser, Device.class, deviceId, false);
        Position afterRevocation = position(deviceId);
        manager.updatePosition(false, afterRevocation);
        manager.updateDevice(false, device);
        Event event = new Event();
        event.setDeviceId(deviceId);
        manager.updateEvent(false, firstUser, event);
        manager.updateEvent(false, secondUser, event);
        verify(firstListener, never()).onUpdatePosition(afterRevocation);
        verify(secondListener).onUpdatePosition(afterRevocation);
        verify(firstListener, never()).onUpdateDevice(device);
        verify(secondListener).onUpdateDevice(device);
        verify(firstListener, never()).onUpdateEvent(event);
        verify(secondListener).onUpdateEvent(event);
    }

    @Test
    public void preservesDeviceUpdatesWhenGroupAccessRemainsAfterDirectRevocation() throws Exception {
        long deviceId = 50;
        long userId = 10;
        Device device = new Device();
        device.setId(deviceId);
        Storage storage = mock(Storage.class);
        when(storage.getObjects(eq(Device.class), any())).thenReturn(List.of(device));
        when(storage.getObject(eq(Device.class), any())).thenReturn(device);
        var manager = new ConnectionManager(mock(Config.class), null, storage, null,
                mock(BroadcastService.class), null);
        var listener = mock(ConnectionManager.UpdateListener.class);
        manager.addListener(userId, listener);

        manager.invalidatePermission(true, User.class, userId, Device.class, deviceId, false);

        Position position = position(deviceId);
        manager.updatePosition(false, position);
        verify(listener).onUpdatePosition(position);
    }

    @Test
    void openListenerRefreshesEffectiveScopeWhenGroupLinkChanges() throws Exception {
        long firstUser = 10;
        long secondUser = 20;
        long groupId = 30;
        Device direct = new Device();
        direct.setId(40);
        Device grouped = new Device();
        grouped.setId(50);
        Storage storage = mock(Storage.class);
        when(storage.getObjects(eq(Device.class), any()))
                .thenReturn(List.of(direct), List.of(grouped), List.of(direct, grouped), List.of(direct));
        var manager = new ConnectionManager(mock(Config.class), null, storage, null,
                mock(BroadcastService.class), null);
        var firstListener = mock(ConnectionManager.UpdateListener.class);
        var secondListener = mock(ConnectionManager.UpdateListener.class);
        manager.addListener(firstUser, firstListener);
        manager.addListener(secondUser, secondListener);

        manager.invalidatePermission(true, User.class, firstUser, Group.class, groupId, true);
        Position granted = position(grouped.getId());
        manager.updatePosition(false, granted);
        verify(firstListener).onUpdatePosition(granted);
        verify(secondListener).onUpdatePosition(granted);

        manager.invalidatePermission(true, User.class, firstUser, Group.class, groupId, false);
        Position revoked = position(grouped.getId());
        Position stillDirect = position(direct.getId());
        manager.updatePosition(false, revoked);
        manager.updatePosition(false, stillDirect);
        verify(firstListener, never()).onUpdatePosition(revoked);
        verify(secondListener).onUpdatePosition(revoked);
        verify(firstListener).onUpdatePosition(stillDirect);
    }

    private Position position(long deviceId) {
        Position position = new Position();
        position.setDeviceId(deviceId);
        return position;
    }
}
