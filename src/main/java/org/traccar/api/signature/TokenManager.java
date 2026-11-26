/*
 * Copyright 2022 - 2025 Anton Tananaev (anton@traccar.org)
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
package org.traccar.api.signature;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.codec.binary.Base64;
import org.traccar.model.RevokedToken;
import org.traccar.storage.Storage;
import org.traccar.storage.StorageException;
import org.traccar.storage.query.Columns;
import org.traccar.storage.query.Condition;
import org.traccar.storage.query.Request;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Date;
import java.util.concurrent.TimeUnit;

@Singleton
public class TokenManager {

    private static final int DEFAULT_EXPIRATION_DAYS = 7;
    private static final int PASSWORD_RESET_EXPIRATION_MINUTES = 15;
    private static final byte[] PASSWORD_RESET_DOMAIN =
            "traccar-password-reset-v1:".getBytes(StandardCharsets.US_ASCII);

    private final ObjectMapper objectMapper;
    private final CryptoManager cryptoManager;
    private final Storage storage;

    private final SecureRandom random = new SecureRandom();

    public static class TokenData {
        @JsonProperty("i")
        private long id;
        @JsonProperty("u")
        private long userId;
        @JsonProperty("e")
        private Date expiration;

        public long getId() {
            return id;
        }

        public long getUserId() {
            return userId;
        }

        public Date getExpiration() {
            return expiration;
        }
    }

    @Inject
    public TokenManager(ObjectMapper objectMapper, CryptoManager cryptoManager, Storage storage) {
        this.objectMapper = objectMapper;
        this.cryptoManager = cryptoManager;
        this.storage = storage;
    }

    public String generateToken(long userId) throws IOException, GeneralSecurityException, StorageException {
        return generateToken(userId, null);
    }

    public String generateToken(
            long userId, Date expiration) throws IOException, GeneralSecurityException, StorageException {
        return generateToken(userId, expiration, new byte[0]);
    }

    public String generatePasswordResetToken(long userId)
            throws IOException, GeneralSecurityException, StorageException {
        Date expiration = new Date(System.currentTimeMillis()
                + TimeUnit.MINUTES.toMillis(PASSWORD_RESET_EXPIRATION_MINUTES));
        return generateToken(userId, expiration, PASSWORD_RESET_DOMAIN);
    }

    private String generateToken(long userId, Date expiration, byte[] domain)
            throws IOException, GeneralSecurityException, StorageException {
        TokenData data = new TokenData();
        data.userId = userId;
        data.id = random.nextLong() & Long.MAX_VALUE;
        if (expiration != null) {
            data.expiration = expiration;
        } else {
            data.expiration = new Date(System.currentTimeMillis() + TimeUnit.DAYS.toMillis(DEFAULT_EXPIRATION_DAYS));
        }
        byte[] encoded = objectMapper.writeValueAsBytes(data);
        byte[] message = Arrays.copyOf(domain, domain.length + encoded.length);
        System.arraycopy(encoded, 0, message, domain.length, encoded.length);
        return Base64.encodeBase64URLSafeString(cryptoManager.sign(message));
    }

    public TokenData verifyToken(String token) throws IOException, GeneralSecurityException, StorageException {
        return verifyTokenData(decodeToken(token));
    }

    public TokenData consumePasswordResetToken(String token)
            throws IOException, GeneralSecurityException, StorageException {
        byte[] message = cryptoManager.verify(Base64.decodeBase64(token));
        int offset = PASSWORD_RESET_DOMAIN.length;
        if (message.length <= offset || !Arrays.equals(message, 0, offset, PASSWORD_RESET_DOMAIN, 0, offset)) {
            throw new SecurityException("Unexpected token purpose");
        }
        TokenData data = verifyTokenData(
                objectMapper.readValue(message, offset, message.length - offset, TokenData.class));
        // The primary key makes consumption exclusive even across concurrent requests.
        RevokedToken revoked = new RevokedToken();
        revoked.setId(data.getId());
        storage.addObject(revoked, new Request(new Columns.Include("id")));
        return data;
    }

    private TokenData verifyTokenData(TokenData data) throws StorageException {
        if (data.expiration == null || !data.expiration.after(new Date())) {
            throw new SecurityException("Token has expired");
        }
        var revoked = storage.getObject(RevokedToken.class, new Request(
                new Columns.All(), new Condition.Equals("id", data.getId())));
        if (revoked != null) {
            throw new SecurityException("Token has been revoked");
        }
        return data;
    }

    public TokenData decodeToken(String token) throws IOException, GeneralSecurityException, StorageException {
        byte[] encoded = cryptoManager.verify(Base64.decodeBase64(token));
        return objectMapper.readValue(encoded, TokenData.class);
    }

}
