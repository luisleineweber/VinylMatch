package com.hctamlyniv.discogs;

import java.io.IOException;

/** Discogs is rate limiting or failing temporarily. The same request can succeed later. */
public class DiscogsTransientException extends IOException {
    public DiscogsTransientException(String message) {
        super(message);
    }
}
