/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.stamp;

import io.github.mateuszbochen.messenger.Envelope;

/**
 * Tells whether the content of an envelope can be trusted, because it was created in this process or its signature was verified on receipt.
 *
 * <p>It is never read from a transport, and only {@link #trusted()} creates an instance that counts.
 * A transport that yields messages created in this process adds {@code TrustStamp.trusted()} to them.
 */
public final class TrustStamp implements NonSendableStamp {

    private final boolean trusted;

    private TrustStamp(boolean trusted) {
        this.trusted = trusted;
    }

    public static TrustStamp trusted() {
        return new TrustStamp(true);
    }

    /** Marks an envelope as untrusted when it loses the ReceivedStamp that tells it came from a transport. */
    public static TrustStamp untrusted() {
        return new TrustStamp(false);
    }

    public boolean isTrusted() {
        return trusted;
    }

    /**
     * Tells whether an envelope can be trusted: its last TrustStamp decides, and without one, an envelope that no transport delivered
     * was dispatched in this process.
     */
    public static boolean isEnvelopeTrusted(Envelope envelope) {
        TrustStamp stamp = envelope.last(TrustStamp.class);

        return stamp == null ? !envelope.has(ReceivedStamp.class) : stamp.isTrusted();
    }

    /** Tells whether the envelope carries a stamp that explicitly trusts it. */
    public static boolean isExplicitlyTrusted(Envelope envelope) {
        TrustStamp stamp = envelope.last(TrustStamp.class);

        return stamp != null && stamp.isTrusted();
    }
}
