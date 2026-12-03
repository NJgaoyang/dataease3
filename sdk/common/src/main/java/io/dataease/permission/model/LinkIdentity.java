package io.dataease.permission.model;

/** Verified share-link identity. */
public record LinkIdentity(Long shareId, Long creator, Long resourceId, Long orgId) { }
