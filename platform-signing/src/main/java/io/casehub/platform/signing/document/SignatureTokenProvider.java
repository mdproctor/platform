package io.casehub.platform.signing.document;

import eu.europa.esig.dss.model.x509.CertificateToken;
import eu.europa.esig.dss.token.DSSPrivateKeyEntry;
import eu.europa.esig.dss.token.SignatureTokenConnection;

import java.util.List;

public interface SignatureTokenProvider {

    boolean isAvailable();

    SignatureTokenConnection getToken();

    DSSPrivateKeyEntry resolveKey(String tenancyId);

    List<DSSPrivateKeyEntry> getKeys();

    default CertificateToken[] resolveCertificateChain(DSSPrivateKeyEntry key) {
        return key.getCertificateChain();
    }
}
