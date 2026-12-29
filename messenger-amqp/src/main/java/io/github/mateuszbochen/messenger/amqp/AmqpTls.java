/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.amqp;

import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.util.Throwables;

import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.Collection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509ExtendedTrustManager;

/**
 * How to secure the connection.
 *
 * @param cacert path of the certificates to trust, or null for the ones that the JVM trusts
 * @param cert   path of the client certificate, or null
 * @param key    path of the key of the client certificate, or null
 * @param verify whether to verify the certificate and the name of the server
 */
record AmqpTls(String cacert, String cert, String key, boolean verify) {

    private static final Pattern PRIVATE_KEY = Pattern.compile("-----BEGIN PRIVATE KEY-----(.*?)-----END PRIVATE KEY-----", Pattern.DOTALL);

    AmqpTls {
        if ((cert == null) != (key == null)) {
            throw new InvalidArgumentException("The options \"cert\" and \"key\" of the AMQP Messenger transport must be used together.");
        }
    }

    SSLContext createContext() {
        try {
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(createKeyManagers(), createTrustManagers(), null);

            return context;
        } catch (IOException | GeneralSecurityException e) {
            throw new InvalidArgumentException("The certificates of the AMQP Messenger transport cannot be read: " + Throwables.describe(e), e);
        }
    }

    private TrustManager[] createTrustManagers() throws IOException, GeneralSecurityException {
        if (!verify) {
            return new TrustManager[] {new TrustAll()};
        }
        if (cacert == null) {
            return null;
        }
        KeyStore store = createStore();
        int index = 0;
        for (Certificate certificate : readCertificates(cacert)) {
            store.setCertificateEntry("ca" + index++, certificate);
        }
        TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(store);

        return factory.getTrustManagers();
    }

    private KeyManager[] createKeyManagers() throws IOException, GeneralSecurityException {
        if (cert == null) {
            return null;
        }
        KeyStore store = createStore();
        store.setKeyEntry("client", readKey(), new char[0], readCertificates(cert).toArray(Certificate[]::new));
        KeyManagerFactory factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        factory.init(store, new char[0]);

        return factory.getKeyManagers();
    }

    private PrivateKey readKey() throws IOException, GeneralSecurityException {
        Matcher matcher = PRIVATE_KEY.matcher(Files.readString(Path.of(key)));
        if (!matcher.find()) {
            throw new InvalidKeySpecException("\"%s\" must hold an unencrypted PKCS#8 key (BEGIN PRIVATE KEY).".formatted(key));
        }
        PKCS8EncodedKeySpec spec = new PKCS8EncodedKeySpec(Base64.getMimeDecoder().decode(matcher.group(1)));
        for (String algorithm : List.of("RSA", "EC", "EdDSA")) {
            try {
                return KeyFactory.getInstance(algorithm).generatePrivate(spec);
            } catch (InvalidKeySpecException e) {
                // the key is of another type
            }
        }
        throw new InvalidKeySpecException("The type of the key \"%s\" is not supported.".formatted(key));
    }

    private static Collection<? extends Certificate> readCertificates(String path) throws IOException, GeneralSecurityException {
        try (InputStream input = Files.newInputStream(Path.of(path))) {
            return CertificateFactory.getInstance("X.509").generateCertificates(input);
        }
    }

    private static KeyStore createStore() throws IOException, GeneralSecurityException {
        KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
        store.load(null, null);

        return store;
    }

    /** Extends the class that also receives the connection, since the JVM would otherwise add checks of its own. */
    private static final class TrustAll extends X509ExtendedTrustManager {
        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, Socket socket) {
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket) {
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine) {
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine) {
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) {
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) {
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }
}
