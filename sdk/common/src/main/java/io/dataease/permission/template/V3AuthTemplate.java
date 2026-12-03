package io.dataease.permission.template;

import io.dataease.permission.model.V3BaseUser;

public interface V3AuthTemplate {
    V3BaseUser getUserInfo(Long uid);
}
