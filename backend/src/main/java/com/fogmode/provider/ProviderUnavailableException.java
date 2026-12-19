package com.fogmode.provider;

public class ProviderUnavailableException extends RuntimeException {
    private final String providerName;

    public ProviderUnavailableException(String providerName, String message) {
        super(message);
        this.providerName = providerName;
    }

    public ProviderUnavailableException(String providerName, String message, Throwable cause) {
        super(message, cause);
        this.providerName = providerName;
    }

    public String getProviderName() {
        return providerName;
    }
}
