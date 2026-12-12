package com.opspilot.gateway.security;

public class GatewayFailure extends RuntimeException {
    public final int status;
    public final long retryAfter;
    public GatewayFailure(int status,String message){this(status,message,0);}
    public GatewayFailure(int status,String message,long retryAfter){super(message);this.status=status;this.retryAfter=retryAfter;}
}
