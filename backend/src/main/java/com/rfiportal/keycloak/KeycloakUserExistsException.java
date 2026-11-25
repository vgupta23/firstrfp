package com.rfiportal.keycloak;

/** Keycloak answered 409 to a create-user request (username or email already taken). */
public class KeycloakUserExistsException extends RuntimeException {
    public KeycloakUserExistsException(String message, Throwable cause) {
        super(message, cause);
    }
}
