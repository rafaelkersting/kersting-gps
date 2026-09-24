/*
 * Copyright 2015 - 2026 Anton Tananaev (anton@traccar.org)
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
import org.traccar.api.BaseObjectResource;
import org.traccar.api.security.AccessPermissions;
import org.traccar.api.security.ProvisioningAccessService;
import org.traccar.database.MediaManager;
import org.traccar.helper.LogAction;
import org.traccar.model.Device;
import org.traccar.model.DeviceAppearance;
import org.traccar.model.ObjectOperation;
import org.traccar.model.DeviceAccumulators;
import org.traccar.model.LinkedDevice;
import org.traccar.model.Position;
import org.traccar.model.User;
import org.traccar.session.ConnectionManager;
import org.traccar.session.cache.CacheManager;
import org.traccar.storage.StorageException;
import org.traccar.storage.query.Columns;
import org.traccar.storage.query.Condition;
import org.traccar.storage.query.Order;
import org.traccar.storage.query.Request;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Date;
import java.util.LinkedList;
import java.util.List;
import java.util.stream.Stream;

@Path("devices")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class DeviceResource extends BaseObjectResource<Device> {

    private static final int DEFAULT_BUFFER_SIZE = 8192;
    private static final int IMAGE_SIZE_LIMIT = 500000;
    private static final List<String> IMAGE_EXTENSIONS = List.of("jpg", "png", "gif", "webp");

    @Inject
    private CacheManager cacheManager;

    @Inject
    private ConnectionManager connectionManager;

    @Inject
    private MediaManager mediaManager;

    @Inject
    private LogAction actionLogger;

    @Inject
    private ProvisioningAccessService provisioningAccessService;

    @Context
    private HttpServletRequest request;

    public DeviceResource() {
        super(Device.class);
    }

    @Override
    protected String getViewAccessPermission() {
        return AccessPermissions.DEVICE_VIEW;
    }

    @Override
    protected String getCreateAccessPermission() {
        return AccessPermissions.DEVICE_CREATE;
    }

    @Override
    protected String getEditAccessPermission() {
        return AccessPermissions.DEVICE_EDIT;
    }

    @Override
    protected String getDeleteAccessPermission() {
        return AccessPermissions.DEVICE_DELETE;
    }

    @GET
    public Stream<Device> get(
            @QueryParam("all") boolean all, @QueryParam("userId") long userId,
            @QueryParam("uniqueId") List<String> uniqueIds,
            @QueryParam("id") List<Long> deviceIds,
            @QueryParam("deviceId") long linkedFromDeviceId,
            @QueryParam("excludeAttributes") boolean excludeAttributes,
            @QueryParam("limit") int limit, @QueryParam("offset") int offset,
            @QueryParam("keyword") String keyword) throws StorageException {

        checkAccessPermission(AccessPermissions.DEVICE_VIEW);

        Columns columns = excludeAttributes ? new Columns.Exclude("attributes") : new Columns.All();

        if (!uniqueIds.isEmpty() || !deviceIds.isEmpty()) {

            List<Device> result = new LinkedList<>();
            for (String uniqueId : uniqueIds) {
                result.addAll(storage.getObjects(Device.class, new Request(
                        columns,
                        new Condition.And(
                                new Condition.Equals("uniqueId", uniqueId),
                                new Condition.Permission(User.class, getUserId(), Device.class)))));
            }
            for (Long deviceId : deviceIds) {
                result.addAll(storage.getObjects(Device.class, new Request(
                        columns,
                        new Condition.And(
                                new Condition.Equals("id", deviceId),
                                new Condition.Permission(User.class, getUserId(), Device.class)))));
            }
            return result.stream();

        } else {

            var conditions = new LinkedList<Condition>();

            if (all) {
                if (permissionsService.notAdmin(getUserId())) {
                    conditions.add(new Condition.Permission(User.class, getUserId(), baseClass));
                }
            } else {
                if (userId == 0) {
                    conditions.add(new Condition.Permission(User.class, getUserId(), baseClass));
                } else {
                    permissionsService.checkUser(getUserId(), userId);
                    conditions.add(new Condition.Permission(User.class, userId, baseClass).excludeGroups());
                }
            }

            if (linkedFromDeviceId > 0) {
                permissionsService.checkPermission(Device.class, getUserId(), linkedFromDeviceId);
                conditions.add(new Condition.Permission(
                        Device.class, linkedFromDeviceId, LinkedDevice.class).excludeGroups());
            }

            if (keyword != null && !keyword.isEmpty()) {
                conditions.add(new Condition.Contains(
                        List.of("name", "uniqueId", "phone", "model", "contact"), keyword));
            }

            return storage.getObjectsStream(baseClass, new Request(
                    columns, Condition.merge(conditions), new Order("name", false, limit, offset)));

        }
    }

    @Override
    @POST
    public Response add(Device entity) throws Exception {
        provisioningAccessService.checkDeviceMutation(getUserId(), entity);
        return super.add(entity);
    }

    @Override
    @Path("{id}")
    @PUT
    public Response update(Device entity) throws Exception {
        provisioningAccessService.checkDeviceMutation(getUserId(), entity);
        Device current = storage.getObject(Device.class, new Request(
                new Columns.Include("groupId"), new Condition.Equals("id", entity.getId())));
        if (current != null && current.getGroupId() != entity.getGroupId()) {
            checkAccessPermission(AccessPermissions.DEVICE_CHANGE_GROUP);
        }
        return super.update(entity);
    }

    @Path("{id}/accumulators")
    @PUT
    public Response updateAccumulators(DeviceAccumulators entity) throws Exception {
        permissionsService.checkPermission(Device.class, getUserId(), entity.getDeviceId());
        permissionsService.checkEdit(getUserId(), Device.class, false, false);
        checkAccessPermission(AccessPermissions.DEVICE_EDIT);

        Position position = storage.getObject(Position.class, new Request(
                new Columns.All(), new Condition.LatestPositions(entity.getDeviceId())));
        if (position != null) {
            if (entity.getTotalDistance() != null) {
                position.getAttributes().put(Position.KEY_TOTAL_DISTANCE, entity.getTotalDistance());
            }
            if (entity.getHours() != null) {
                position.getAttributes().put(Position.KEY_HOURS, entity.getHours());
            }
            position.setServerTime(new Date());
            position.setId(storage.addObject(position, new Request(new Columns.Exclude("id"))));

            Device device = new Device();
            device.setId(position.getDeviceId());
            device.setPositionId(position.getId());
            storage.updateObject(device, new Request(
                    new Columns.Include("positionId"),
                    new Condition.Equals("id", device.getId())));

            var key = new Object();
            try {
                cacheManager.addDevice(position.getDeviceId(), key);
                cacheManager.updatePosition(position);
                connectionManager.updatePosition(true, position);
            } finally {
                cacheManager.removeDevice(position.getDeviceId(), key);
            }
        } else {
            throw new IllegalArgumentException();
        }

        actionLogger.resetAccumulators(request, getUserId(), entity.getDeviceId());
        return Response.noContent().build();
    }

    private String imageExtension(String type, boolean allowGif) {
        return switch (type) {
            case "image/jpeg" -> "jpg";
            case "image/png" -> "png";
            case "image/gif" -> {
                if (allowGif) {
                    yield "gif";
                }
                throw new IllegalArgumentException("Unsupported image type");
            }
            case "image/webp" -> "webp";
            default -> throw new IllegalArgumentException("Unsupported image type");
        };
    }

    private Response uploadImageFile(
            long deviceId, File file, String type, String name, boolean allowGif, String permission)
            throws StorageException, IOException {
        checkAppearanceWrite(deviceId, permission);
        if ("marker".equals(name)
                && !accessControlService.getEffectiveAccess(getUserId()).legacy()) {
            accessControlService.checkPermission(getUserId(), AccessPermissions.MAP_MARKER);
        }

        Device device = storage.getObject(Device.class, new Request(
                new Columns.All(),
                new Condition.And(
                        new Condition.Equals("id", deviceId),
                        new Condition.Permission(User.class, getUserId(), Device.class))));
        if (device != null) {
            String extension = imageExtension(type, allowGif);
            try (var input = new FileInputStream(file);
                    var output = mediaManager.createFileStream(device.getUniqueId(), name, extension)) {

                long transferred = 0;
                byte[] buffer = new byte[DEFAULT_BUFFER_SIZE];
                int read;
                while ((read = input.read(buffer, 0, buffer.length)) >= 0) {
                    output.write(buffer, 0, read);
                    transferred += read;
                    if (transferred > IMAGE_SIZE_LIMIT) {
                        throw new IllegalArgumentException("Image size limit exceeded");
                    }
                }
            }
            for (String existingExtension : IMAGE_EXTENSIONS) {
                if (!existingExtension.equals(extension) && (allowGif || !existingExtension.equals("gif"))) {
                    mediaManager.deleteFile(device.getUniqueId(), name + "." + existingExtension);
                }
            }
            return Response.ok(name + "." + extension).build();
        }
        return Response.status(Response.Status.NOT_FOUND).build();
    }

    private Response deleteImageFiles(long deviceId, String name, boolean allowGif)
            throws StorageException, IOException {
        String permission = name.equals("device") ? AccessPermissions.CARD_IMAGE : AccessPermissions.CUSTOM_UPLOAD;
        checkAppearanceWrite(deviceId, permission);
        if ("marker".equals(name)
                && !accessControlService.getEffectiveAccess(getUserId()).legacy()) {
            accessControlService.checkPermission(getUserId(), AccessPermissions.MAP_MARKER);
        }

        Device device = storage.getObject(Device.class, new Request(
                new Columns.All(),
                new Condition.And(
                        new Condition.Equals("id", deviceId),
                        new Condition.Permission(User.class, getUserId(), Device.class))));
        if (device != null) {
            for (String extension : IMAGE_EXTENSIONS) {
                if (allowGif || !extension.equals("gif")) {
                    mediaManager.deleteFile(device.getUniqueId(), name + "." + extension);
                }
            }
            return Response.noContent().build();
        }
        return Response.status(Response.Status.NOT_FOUND).build();
    }

    @Path("{id}/image")
    @POST
    @Consumes("image/*")
    public Response uploadImage(
            @PathParam("id") long deviceId, File file,
            @HeaderParam(HttpHeaders.CONTENT_TYPE) String type) throws StorageException, IOException {
        return uploadImageFile(deviceId, file, type, "device", true, AccessPermissions.CARD_IMAGE);
    }

    @Path("{id}/image")
    @DELETE
    public Response deleteImage(@PathParam("id") long deviceId) throws StorageException, IOException {
        return deleteImageFiles(deviceId, "device", true);
    }

    @Path("{id}/marker")
    @POST
    @Consumes({"image/jpeg", "image/png", "image/webp"})
    public Response uploadMarker(
            @PathParam("id") long deviceId, File file,
            @HeaderParam(HttpHeaders.CONTENT_TYPE) String type) throws StorageException, IOException {
        return uploadImageFile(deviceId, file, type, "marker", false, AccessPermissions.CUSTOM_UPLOAD);
    }

    @Path("{id}/marker")
    @DELETE
    public Response deleteMarker(@PathParam("id") long deviceId) throws StorageException, IOException {
        return deleteImageFiles(deviceId, "marker", false);
    }

    private void checkAppearanceWrite(long deviceId, String permission) throws StorageException {
        permissionsService.checkPermission(Device.class, getUserId(), deviceId);
        var effectiveAccess = accessControlService.getEffectiveAccess(getUserId());
        if (effectiveAccess.legacy()) {
            permissionsService.checkEdit(getUserId(), Device.class, false, false);
            return;
        }
        if (!permissionsService.getUser(getUserId()).getAdministrator()
                && (permissionsService.getServer().getReadonly()
                || permissionsService.getServer().getDeviceReadonly()
                || permissionsService.getUser(getUserId()).getReadonly())) {
            throw new SecurityException("Write access denied");
        }
        accessControlService.checkPermission(getUserId(), AccessPermissions.APPEARANCE_VIEW);
        accessControlService.checkPermission(getUserId(), permission);
    }

    @Path("{id}/appearance")
    @GET
    public DeviceAppearance getAppearance(@PathParam("id") long deviceId) throws StorageException {
        permissionsService.checkPermission(Device.class, getUserId(), deviceId);
        accessControlService.checkPermission(getUserId(), AccessPermissions.APPEARANCE_VIEW);
        Device device = storage.getObject(Device.class, new Request(
                new Columns.Include("attributes"), new Condition.Equals("id", deviceId)));
        if (device == null) {
            throw new IllegalArgumentException("Device not found");
        }
        DeviceAppearance appearance = new DeviceAppearance();
        appearance.setCardImage((String) device.getAttributes().get("deviceImage"));
        appearance.setMapMarker((String) device.getAttributes().get("mapMarker"));
        appearance.setMarker3d((String) device.getAttributes().get("mapMarker3d"));
        appearance.setMarkerCategory((String) device.getAttributes().get("mapMarker3dCategory"));
        appearance.setMarkerModel((String) device.getAttributes().get("mapMarker3dModel"));
        appearance.setMarkerColor((String) device.getAttributes().get("mapMarker3dColor"));
        return appearance;
    }

    @Path("{id}/appearance")
    @PUT
    public DeviceAppearance updateAppearance(
            @PathParam("id") long deviceId, DeviceAppearance appearance) throws Exception {
        checkAppearanceWrite(deviceId, AccessPermissions.APPEARANCE_VIEW);
        Device device = storage.getObject(Device.class, new Request(
                new Columns.Include("id", "attributes"), new Condition.Equals("id", deviceId)));
        if (device == null) {
            throw new IllegalArgumentException("Device not found");
        }
        checkAppearanceChange(device, "deviceImage", appearance.getCardImage(), AccessPermissions.CARD_IMAGE);
        checkAppearanceChange(device, "mapMarker", appearance.getMapMarker(), AccessPermissions.MAP_MARKER);
        checkAppearanceChange(device, "mapMarker3d", appearance.getMarker3d(), AccessPermissions.MARKER_3D);
        checkAppearanceChange(
                device, "mapMarker3dCategory", appearance.getMarkerCategory(), AccessPermissions.MARKER_MODEL);
        checkAppearanceChange(
                device, "mapMarker3dModel", appearance.getMarkerModel(), AccessPermissions.MARKER_MODEL);
        checkAppearanceChange(
                device, "mapMarker3dColor", appearance.getMarkerColor(), AccessPermissions.MARKER_COLOR);
        updateAppearanceAttribute(device, "deviceImage", appearance.getCardImage());
        updateAppearanceAttribute(device, "mapMarker", appearance.getMapMarker());
        updateAppearanceAttribute(device, "mapMarker3d", appearance.getMarker3d());
        updateAppearanceAttribute(device, "mapMarker3dCategory", appearance.getMarkerCategory());
        updateAppearanceAttribute(device, "mapMarker3dModel", appearance.getMarkerModel());
        updateAppearanceAttribute(device, "mapMarker3dColor", appearance.getMarkerColor());
        storage.updateObject(device, new Request(
                new Columns.Include("attributes"), new Condition.Equals("id", deviceId)));
        cacheManager.invalidateObject(true, Device.class, deviceId, ObjectOperation.UPDATE);
        actionLogger.edit(request, getUserId(), device);
        return appearance;
    }

    private void updateAppearanceAttribute(Device device, String key, String value) {
        if (value != null && !value.isBlank()) {
            device.getAttributes().put(key, value);
        } else {
            device.getAttributes().remove(key);
        }
    }

    private void checkAppearanceChange(Device device, String key, String value, String permission)
            throws StorageException {
        Object currentValue = device.getAttributes().get(key);
        String normalizedValue = value != null && !value.isBlank() ? value : null;
        if (!java.util.Objects.equals(currentValue, normalizedValue)) {
            accessControlService.checkPermission(getUserId(), permission);
        }
    }

}
