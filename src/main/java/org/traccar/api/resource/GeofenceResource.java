/*
 * Copyright 2016 - 2026 Anton Tananaev (anton@traccar.org)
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

import java.util.List;

import org.traccar.api.ExtendedObjectResource;
import org.traccar.api.security.AccessPermissions;
import org.traccar.model.Device;
import org.traccar.model.Geofence;
import org.traccar.model.User;
import org.traccar.storage.StorageException;
import org.traccar.storage.query.Columns;
import org.traccar.storage.query.Condition;
import org.traccar.storage.query.Order;
import org.traccar.storage.query.Request;

import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

@Path("geofences")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class GeofenceResource extends ExtendedObjectResource<Geofence> {

    public GeofenceResource() {
        super(Geofence.class, "name", List.of("name"));
    }

    @Override
    protected String getViewAccessPermission() {
        return AccessPermissions.GEOFENCE_VIEW;
    }

    @Override
    protected String getCreateAccessPermission() {
        return AccessPermissions.GEOFENCE_CREATE;
    }

    @Override
    protected String getEditAccessPermission() {
        return AccessPermissions.GEOFENCE_EDIT;
    }

    @Override
    protected String getDeleteAccessPermission() {
        return AccessPermissions.GEOFENCE_DELETE;
    }

    @GET
    @Path("{id}/devices")
    public List<Device> getLinkedDevices(@PathParam("id") long geofenceId) throws StorageException {
        long userId = getUserId();
        accessControlService.checkPermission(userId, AccessPermissions.GEOFENCE_VIEW);
        accessControlService.checkPermission(userId, AccessPermissions.DEVICE_VIEW);
        try {
            permissionsService.checkPermission(Geofence.class, userId, geofenceId);
        } catch (SecurityException ignored) {
            throw new ForbiddenException();
        }
        return storage.getObjects(Device.class, new Request(
                new Columns.Include("id", "name"),
                new Condition.And(
                        new Condition.Permission(User.class, userId, Device.class),
                        new Condition.Permission(Device.class, Geofence.class, geofenceId).excludeGroups()),
                new Order("name", false, 0, 0)));
    }

}
