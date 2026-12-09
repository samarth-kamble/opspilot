package com.opspilot.identity.persistence;

public enum Provider {
    CREDENTIAL("credential"), GOOGLE("google"), GITHUB("github");

    private final String value;

    Provider(String value) { this.value = value; }
    public String value() { return value; }
}
