package io.dataease.api.permissions.user.vo;

/** Returned only by the authorized creation/reset operation; never persisted in plaintext. */
public record UserCredentialVO(String userId,String account,String password,long expiresAt) {
    @Override public String toString(){return "UserCredentialVO[redacted]";}
}
