package io.dataease.api.xpack.settings.vo;

import lombok.Data;

import java.io.Serializable;

@Data
public class XpackSaml2VO implements Serializable {

    private String idpMetaUrl;
    private String spEntityId;
    private String spAcs;

    private String idpSsoUrl;
    private String idpEntityId;
    private String idpLogoutUrl;

    private String privateKey;
    private String certificate;

    private String mapping;


    private int assertionValidityTime = 300;
    private boolean wantAssertionsSigned = true;
    private boolean wantAuthnRequestsSigned = true;

}
