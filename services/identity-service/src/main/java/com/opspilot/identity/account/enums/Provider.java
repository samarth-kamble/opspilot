package com.opspilot.identity.account.enums;

public enum Provider {
    CREDENTIAL("credential"), GOOGLE("google"), GITHUB("github");

    private final String value;

    Provider(String value) { this.value = value; }
    public String value() { return value; }
}
