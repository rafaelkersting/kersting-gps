/*
 * Copyright 2017 - 2026 Anton Tananaev (anton@traccar.org)
 * Copyright 2017 Andrey Kunitsyn (andrey@traccar.org)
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

import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.UriInfo;
import org.traccar.api.BaseResource;
import org.traccar.api.security.AccessPermissions;
import org.traccar.api.security.ProvisioningAccessService;
import org.traccar.command.SystemCommandService;
import org.traccar.helper.LogAction;
import org.traccar.model.BaseModel;
import org.traccar.model.Command;
import org.traccar.model.Device;
import org.traccar.model.Geofence;
import org.traccar.model.Group;
import org.traccar.model.Permission;
import org.traccar.model.User;
import org.traccar.model.UserRestrictions;
import org.traccar.session.ConnectionManager;
import org.traccar.session.cache.CacheManager;
import org.traccar.storage.StorageException;
import org.traccar.storage.query.Columns;
import org.traccar.storage.query.Condition;
import org.traccar.storage.query.Request;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

@Path("permissions")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class PermissionsResource  extends BaseResource {

    @Inject
    private CacheManager cacheManager;

    @Inject
    private ConnectionManager connectionManager;

    @Inject
    private LogAction actionLogger;

    @Inject
    private SystemCommandService systemCommandService;

    @Inject
    private ProvisioningAccessService provisioningAccessService;

    @Context
    private HttpServletRequest request;

    private void invalidatePermission(Permission permission, boolean link) throws Exception {
        connectionManager.invalidatePermission(
                true, permission.getOwnerClass(), permission.getOwnerId(),
                permission.getPropertyClass(), permission.getPropertyId(), link);
        cacheManager.invalidatePermission(
                true, permission.getOwnerClass(), permission.getOwnerId(),
                permission.getPropertyClass(), permission.getPropertyId(), link);
    }

    private void checkPermission(Permission permission) throws StorageException {
        provisioningAccessService.checkPermission(getUserId(), permission);
        if (permission.getPropertyClass().equals(Geofence.class)
                && (permission.getOwnerClass().equals(Device.class)
                || permission.getOwnerClass().equals(Group.class))) {
            accessControlService.checkPermission(getUserId(), AccessPermissions.GEOFENCE_EDIT);
        }
        if (permission.getOwnerClass().equals(User.class)
                && (permission.getPropertyClass().equals(Device.class)
                || permission.getPropertyClass().equals(Group.class))) {
            accessControlService.checkPermission(getUserId(), AccessPermissions.USER_LINK_SCOPE);
        }
        if (permissionsService.notAdmin(getUserId())) {
            long commandId = permission.getOwnerClass().equals(Command.class) ? permission.getOwnerId()
                    : permission.getPropertyClass().equals(Command.class) ? permission.getPropertyId() : 0;
            if (commandId > 0 && systemCommandService.isSystemCommand(commandId)) {
                throw new SecurityException("System command permissions require an administrator");
            }
            permissionsService.checkPermission(permission.getOwnerClass(), getUserId(), permission.getOwnerId());
            permissionsService.checkPermission(permission.getPropertyClass(), getUserId(), permission.getPropertyId());
        }
    }

    private void checkPermissionTypes(List<LinkedHashMap<String, Long>> entities) {
        Set<String> keys = null;
        for (LinkedHashMap<String, Long> entity: entities) {
            if (keys != null & !entity.keySet().equals(keys)) {
                throw new WebApplicationException(Response.status(Response.Status.BAD_REQUEST).build());
            }
            keys = entity.keySet();
        }
    }

    @GET
    public List<Permission> get(@Context UriInfo uriInfo) throws StorageException {
        permissionsService.checkAdmin(getUserId());
        String[] parameters = uriInfo.getRequestUri().getQuery().split("&");
        String[] owner = parameters[0].split("=");
        String[] property = parameters[1].split("=");
        Class<? extends BaseModel> ownerClass = Permission.getKeyClass(owner[0]);
        long ownerId = Long.parseLong(owner[1]);
        Class<? extends BaseModel> propertyClass = Permission.getKeyClass(property[0]);
        long propertyId = Long.parseLong(property[1]);
        return storage.getPermissions(ownerClass, ownerId, propertyClass, propertyId);
    }

    @Path("bulk")
    @POST
    public Response add(List<LinkedHashMap<String, Long>> entities) throws Exception {
        permissionsService.checkRestriction(getUserId(), UserRestrictions::getReadonly);
        checkPermissionTypes(entities);
        for (LinkedHashMap<String, Long> entity: entities) {
            Permission permission = new Permission(entity);
            checkPermission(permission);
            if (!UserDevicePermissionService.add(storage, permission)) {
                continue;
            }
            invalidatePermission(permission, true);
            actionLogger.link(request, getUserId(),
                    permission.getOwnerClass(), permission.getOwnerId(),
                    permission.getPropertyClass(), permission.getPropertyId());
            if (permission.getOwnerClass().equals(User.class)
                    && (permission.getPropertyClass().equals(Device.class)
                    || permission.getPropertyClass().equals(Group.class))) {
                User user = storage.getObject(User.class, new Request(
                        new Columns.All(), new Condition.Equals("id", permission.getOwnerId())));
                SystemCommandService.AssignmentResult result = systemCommandService.assignToUser(user, false, true);
                for (long commandId : result.createdCommandIds()) {
                    actionLogger.link(request, getUserId(), User.class, user.getId(), Command.class, commandId);
                }
                for (long commandId : result.removedCommandIds()) {
                    actionLogger.unlink(request, getUserId(), User.class, user.getId(), Command.class, commandId);
                }
            }
        }
        return Response.noContent().build();
    }

    @POST
    public Response add(LinkedHashMap<String, Long> entity) throws Exception {
        return add(Collections.singletonList(entity));
    }

    @DELETE
    @Path("bulk")
    public Response remove(List<LinkedHashMap<String, Long>> entities) throws Exception {
        permissionsService.checkRestriction(getUserId(), UserRestrictions::getReadonly);
        checkPermissionTypes(entities);
        for (LinkedHashMap<String, Long> entity: entities) {
            Permission permission = new Permission(entity);
            checkPermission(permission);
            if (!UserDevicePermissionService.remove(storage, permission)) {
                continue;
            }
            invalidatePermission(permission, false);
            actionLogger.unlink(request, getUserId(),
                    permission.getOwnerClass(), permission.getOwnerId(),
                    permission.getPropertyClass(), permission.getPropertyId());
            if (permission.getOwnerClass().equals(User.class)
                    && (permission.getPropertyClass().equals(Device.class)
                    || permission.getPropertyClass().equals(Group.class))) {
                User user = storage.getObject(User.class, new Request(
                        new Columns.All(), new Condition.Equals("id", permission.getOwnerId())));
                SystemCommandService.AssignmentResult result = systemCommandService.assignToUser(user, false, true);
                for (long commandId : result.removedCommandIds()) {
                    actionLogger.unlink(request, getUserId(), User.class, user.getId(), Command.class, commandId);
                }
            }
        }
        return Response.noContent().build();
    }

    @DELETE
    public Response remove(LinkedHashMap<String, Long> entity) throws Exception {
        return remove(Collections.singletonList(entity));
    }

}
