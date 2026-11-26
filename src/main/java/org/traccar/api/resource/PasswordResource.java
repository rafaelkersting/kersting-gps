/*
 * Copyright 2021 - 2026 Anton Tananaev (anton@traccar.org)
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

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traccar.api.BaseResource;
import org.traccar.api.signature.TokenManager;
import org.traccar.mail.MailManager;
import org.traccar.model.User;
import org.traccar.notification.TextTemplateFormatter;
import org.traccar.storage.StorageException;
import org.traccar.storage.query.Columns;
import org.traccar.storage.query.Condition;
import org.traccar.storage.query.Request;

import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.mail.MessagingException;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.FormParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

@Path("password")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_FORM_URLENCODED)
public class PasswordResource extends BaseResource {

    private static final Logger LOGGER = LoggerFactory.getLogger(PasswordResource.class);
    private static final Cache<Long, Boolean> RESET_COOLDOWN = CacheBuilder.newBuilder()
            .maximumSize(10_000).expireAfterWrite(1, TimeUnit.MINUTES).build();

    @Inject
    private MailManager mailManager;

    @Inject
    private TokenManager tokenManager;

    @Inject
    private TextTemplateFormatter textTemplateFormatter;

    @Path("reset")
    @PermitAll
    @POST
    public Response reset(@FormParam("email") String email)
            throws StorageException, GeneralSecurityException, IOException {
        if (email == null || email.isBlank() || email.length() > 254) {
            return Response.ok().build();
        }

        User user = storage.getObject(User.class, new Request(
                new Columns.All(), new Condition.Equals("LOWER(email)", email.strip().toLowerCase(Locale.ROOT))));
        if (user != null && !user.getDisabled() && RESET_COOLDOWN.asMap().putIfAbsent(user.getId(), true) == null) {
            var velocityContext = textTemplateFormatter.prepareContext(permissionsService.getServer(), user);
            velocityContext.put("token", tokenManager.generatePasswordResetToken(user.getId()));
            var fullMessage = textTemplateFormatter.formatMessage(velocityContext, "passwordReset", false);
            try {
                mailManager.sendMessage(user, true, fullMessage.subject(), fullMessage.body());
            } catch (MessagingException e) {
                LOGGER.warn("Password reset delivery failed");
            }
        }
        return Response.ok().build();
    }

    @Path("update")
    @PermitAll
    @POST
    public Response update(@FormParam("token") String token, @FormParam("password") String password)
            throws StorageException {

        if (token == null || token.isBlank() || token.length() > 4096
                || password == null || password.isBlank() || password.length() < 12 || password.length() > 128) {
            throw new BadRequestException("Invalid reset link or password length");
        }
        long userId;
        try {
            userId = tokenManager.consumePasswordResetToken(token).getUserId();
        } catch (SecurityException | GeneralSecurityException | IOException
                | IndexOutOfBoundsException | IllegalArgumentException | NegativeArraySizeException e) {
            throw new BadRequestException("Invalid or expired reset link");
        }
        User user = storage.getObject(User.class, new Request(
                new Columns.All(), new Condition.Equals("id", userId)));
        if (user != null && !user.getDisabled()) {
            user.setPassword(password);
            storage.updateObject(user, new Request(
                    new Columns.Include("hashedPassword", "salt"),
                    new Condition.Equals("id", userId)));
            return Response.ok().build();
        }
        return Response.status(Response.Status.NOT_FOUND).build();
    }

}
