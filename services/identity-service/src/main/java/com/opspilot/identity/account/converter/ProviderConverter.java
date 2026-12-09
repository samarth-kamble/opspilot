package com.opspilot.identity.account.converter;

import com.opspilot.identity.account.enums.Provider;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter(autoApply = true)
public class ProviderConverter implements AttributeConverter<Provider, String> {
    @Override
    public String convertToDatabaseColumn(Provider value) {
        return value == null ? null : value.value();
    }

    @Override
    public Provider convertToEntityAttribute(String value) {
        if (value == null) return null;
        for (Provider provider : Provider.values()) {
            if (provider.value().equals(value)) return provider;
        }
        throw new IllegalArgumentException("Unsupported identity provider");
    }
}
