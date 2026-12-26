/*
 * Copyright 2026 DVARA Labs, Inc.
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
package com.dvarahq.gateway.core.tls;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;

import javax.net.ssl.SSLContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.cert.X509Certificate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TrustedCertificatesTest {

    // Self-signed test certificates (public parts only; no private key is kept anywhere). The repository
    // never commits *.pem, so the test writes them to a temporary folder.

    /** One certificate, CN=test-one. */
    private static final String ONE_PEM =
            "-----BEGIN CERTIFICATE-----\n" +
            "MIIBfjCCAQOgAwIBAgIJALVJzCKaJOWXMAoGCCqGSM49BAMDMBMxETAPBgNVBAMT\n" +
            "CHRlc3Qtb25lMCAXDTI2MTIyNjA3MTI0MVoYDzIxMjYxMjAyMDcxMjQxWjATMREw\n" +
            "DwYDVQQDEwh0ZXN0LW9uZTB2MBAGByqGSM49AgEGBSuBBAAiA2IABGNYvguEAKpj\n" +
            "oraCg7/tZFx6K7xhOhHDYJDkZKAOAgwcEr929CSw+9h390Rjx4vb1OMmY2RqaUZ3\n" +
            "y5OWuXxxBu77OioPhaftlpvefUVQJ8lbhnxxGv4yXFLWUcvZPeoQc6MhMB8wHQYD\n" +
            "VR0OBBYEFKfjif/VqYIfjVibL1gd6jlFy7wDMAoGCCqGSM49BAMDA2kAMGYCMQDR\n" +
            "y2v+7YvOHixfYsXe/0d7vjUjFm7ZANfg3wZ65Em8CpD0/0xxbfsjoACuOOe408wC\n" +
            "MQDo8sJamRvhf8JUCb41WF1PmQgsBFCfP40MTnONeWyRGmbJ8KFl6IXshp5Afn5v\n" +
            "BgU=\n" +
            "-----END CERTIFICATE-----\n";

    /** Two certificates, CN=test-two then CN=test-three. */
    private static final String TWO_CERTS_PEM =
            "-----BEGIN CERTIFICATE-----\n" +
            "MIIBfTCCAQOgAwIBAgIJAPeHVOcC4GFFMAoGCCqGSM49BAMDMBMxETAPBgNVBAMT\n" +
            "CHRlc3QtdHdvMCAXDTI2MTIyNjA3MTI0MloYDzIxMjYxMjAyMDcxMjQyWjATMREw\n" +
            "DwYDVQQDEwh0ZXN0LXR3bzB2MBAGByqGSM49AgEGBSuBBAAiA2IABL1Sk1Eh02s7\n" +
            "jCo3VdCEHeJBfeGPjr2KpROowQxePdcfiyrzNG2z31bBxOz3POpuJdfgQlvqLbEW\n" +
            "TUGb+wQ+uS5FnWyJuQj27Jgmv+gVixon3YJ3MJsvz4k8AdCUokG7FKMhMB8wHQYD\n" +
            "VR0OBBYEFHcjlYihwDc2Wxc2X2QzhEVZPM7pMAoGCCqGSM49BAMDA2gAMGUCMQDk\n" +
            "aeESab2PIRM56dmWuYzqvTX9YJ2Pe1DBN3a2dHpspn1T8QMHNi7sDkoCvdGkrswC\n" +
            "MGEHGJrqOGQvKG4TintarC0jtz/Rtfu2LjU6fI/TI0um3prt2/4JCYUIc1mxN1gu\n" +
            "3w==\n" +
            "-----END CERTIFICATE-----\n" +
            "-----BEGIN CERTIFICATE-----\n" +
            "MIIBfzCCAQagAwIBAgIIL9gxLwO3LhcwCgYIKoZIzj0EAwMwFTETMBEGA1UEAxMK\n" +
            "dGVzdC10aHJlZTAgFw0yNjEyMjYwNzEyNDNaGA8yMTI2MTIwMjA3MTI0M1owFTET\n" +
            "MBEGA1UEAxMKdGVzdC10aHJlZTB2MBAGByqGSM49AgEGBSuBBAAiA2IABH40vu99\n" +
            "EelO0HBbmW+/xhyhwznqDE0Mjvq9Qd0pVTNR6LUcDJxn1ZzAAuCOim3sTbtjeLOq\n" +
            "OigwObyxxc6xH0i7oN5FKI+JYCNUWfuGdHS5zCwelvrBQm3PKE3SuRNEhaMhMB8w\n" +
            "HQYDVR0OBBYEFEgk3J+zmnI00cd0xRft9rsunRwjMAoGCCqGSM49BAMDA2cAMGQC\n" +
            "MEUnJWpQ7b051EUl6IVfsdFS0Dgn75D/OZ4hHYdG+1b6Rt4hwfnxrJpPFiY4H4qU\n" +
            "uAIwXubvnfWWx9j7SEplhMvgti0vOwnORYcaRUrhMuUMHm7ZHTtYYIG2PZNW9DAX\n" +
            "E1M2\n" +
            "-----END CERTIFICATE-----\n";

    @TempDir
    Path dir;

    private Path file(String name, String pem) throws Exception {
        return Files.writeString(dir.resolve(name), pem);
    }

    private static String subject(X509Certificate certificate) {
        return certificate.getSubjectX500Principal().getName();
    }

    @Test
    void oneFileWithOneCertificate_givesThatCertificate() throws Exception {
        List<X509Certificate> certificates = TrustedCertificates.load(List.of(file("one.pem", ONE_PEM)));

        assertThat(certificates).hasSize(1);
        assertThat(subject(certificates.get(0))).isEqualTo("CN=test-one");
    }

    @Test
    void twoFiles_giveTheirCertificatesInOrder() throws Exception {
        List<X509Certificate> certificates = TrustedCertificates.load(
                List.of(file("one.pem", ONE_PEM), file("two-certs.pem", TWO_CERTS_PEM)));

        assertThat(certificates).extracting(TrustedCertificatesTest::subject)
                .containsExactly("CN=test-one", "CN=test-two", "CN=test-three");
    }

    @Test
    void aMissingFile_stopsTheStartNamingThePropertyAndTheFile() {
        Path missing = dir.resolve("missing.pem");

        assertThatThrownBy(() -> TrustedCertificates.load(List.of(missing)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(TrustedCertificates.PROPERTY)
                .hasMessageContaining(missing.toString());
    }

    @Test
    void anEmptyFile_stopsTheStart() throws Exception {
        Path empty = file("empty.pem", "");

        assertThatThrownBy(() -> TrustedCertificates.load(List.of(empty)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(TrustedCertificates.PROPERTY)
                .hasMessageContaining(empty.toString())
                .hasMessageContaining("holds no PEM certificate");
    }

    @Test
    void aFileOfPlainText_stopsTheStartNamingTheFile() throws Exception {
        Path text = file("notes.pem", "this is not a certificate\n");

        assertThatThrownBy(() -> TrustedCertificates.load(List.of(text)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(TrustedCertificates.PROPERTY)
                .hasMessageContaining(text.toString());
    }

    @Test
    void propertyUnset_leavesTheDefaultTrustAlone() throws Exception {
        SSLContext before = SSLContext.getDefault();

        new TrustedCertificates().postProcessEnvironment(new MockEnvironment(), null);

        assertThat(SSLContext.getDefault()).isSameAs(before);
    }

    @Test
    void propertyBlank_leavesTheDefaultTrustAlone() throws Exception {
        SSLContext before = SSLContext.getDefault();
        MockEnvironment environment = new MockEnvironment().withProperty(TrustedCertificates.PROPERTY, "   ");

        new TrustedCertificates().postProcessEnvironment(environment, null);

        assertThat(SSLContext.getDefault()).isSameAs(before);
    }
}
