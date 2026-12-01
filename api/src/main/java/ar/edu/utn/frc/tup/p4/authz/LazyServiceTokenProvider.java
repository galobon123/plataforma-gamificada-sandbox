package ar.edu.utn.frc.tup.p4.authz;

import java.util.Collection;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Defers building the starter's {@link HttpServiceTokenProvider} until the first token request. The starter builds it
 * at startup and rejects blank credentials with an {@link IllegalArgumentException}, which would keep the whole
 * application from starting when no client secret is provisioned.
 *
 * <p>The factory supplied by {@link SandboxAuthzConfiguration} invokes the starter's package-private
 * {@code AuthzAutoConfiguration.authzServiceTokenProvider}; recheck that signature whenever the starter version
 * changes. {@link #invalidate()} discards the delegate, and with it the starter's token cache.
 */
final class LazyServiceTokenProvider implements InvalidatableServiceTokenProvider {

    /** Logger for credential problems detected on first use. */
    private static final Logger LOGGER = LoggerFactory.getLogger(LazyServiceTokenProvider.class);

    /** Builds the real provider; may throw {@link IllegalArgumentException} when credentials are blank. */
    private final Supplier<ServiceTokenProvider> factory;

    /** Real provider, memoized after the first successful build. */
    private volatile ServiceTokenProvider resolved;

    /**
     * Creates a provider that builds its delegate on demand.
     * @param delegateFactory builds the real provider
     */
    LazyServiceTokenProvider(final Supplier<ServiceTokenProvider> delegateFactory) {
        this.factory = delegateFactory;
    }

    @Override
    public String token(final String audience, final Collection<String> scopes, final UUID onBehalfOf,
                        final UUID organizationId) {
        return delegate().token(audience, scopes, onBehalfOf, organizationId);
    }

    @Override
    @SuppressWarnings("PMD.NullAssignment") // null is the unresolved state the lazy delegate starts in
    public void invalidate() {
        synchronized (this) {
            resolved = null;
        }
    }

    /**
     * Returns the real provider, building it on first use.
     * @return the memoized delegate
     * @throws ServiceTokenUnavailableException when the service token credentials are not configured
     */
    ServiceTokenProvider delegate() {
        ServiceTokenProvider current = resolved;
        if (current == null) {
            synchronized (this) {
                current = resolved;
                if (current == null) {
                    try {
                        current = factory.get();
                    } catch (IllegalArgumentException e) {
                        LOGGER.warn("Service token credentials are not configured: {}", e.getMessage());
                        throw (ServiceTokenUnavailableException) new ServiceTokenUnavailableException().initCause(e);
                    }
                    resolved = current;
                }
            }
        }
        return current;
    }
}
