/*
 * Copyright © 2026 FurrifyWS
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
package ws.furrify.core.utils;

import feign.FeignException;
import feign.RetryableException;
import org.springframework.cloud.client.circuitbreaker.NoFallbackAvailableException;

/** Helpers for inspecting exceptions from Feign calls wrapped in a circuit breaker. */
public final class FeignErrorUtils {

    // Checked by class name so core does not depend on the Resilience4j circuit breaker module.
    private static final String CALL_NOT_PERMITTED = "io.github.resilience4j.circuitbreaker.CallNotPermittedException";

    private FeignErrorUtils() {
    }

    public static boolean isCircuitBreakerOpen(Throwable t) {
        Throwable cause = t;
        while (cause != null) {
            if (CALL_NOT_PERMITTED.equals(cause.getClass().getName())) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    /** True if the target service is temporarily unavailable (circuit open, 503, or retryable error). */
    public static boolean isServiceUnavailable(Throwable t) {
        Throwable cause = t;
        while (cause != null) {
            if (CALL_NOT_PERMITTED.equals(cause.getClass().getName())
                    || cause instanceof FeignException.ServiceUnavailable
                    || cause instanceof RetryableException) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    /** Unwraps {@link NoFallbackAvailableException} wrappers to return the underlying cause. */
    public static Throwable unwrapCause(Throwable t) {
        Throwable cause = t;
        while (cause instanceof NoFallbackAvailableException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause != null ? cause : t;
    }

    public static String rootCauseMessage(Throwable t) {
        Throwable cause = t;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause.getMessage();
    }

    /** Formats a Feign error as "HTTP <status> - <body>", or returns the cause message otherwise. */
    public static String describe(Throwable t) {
        Throwable cause = unwrapCause(t);
        if (cause instanceof FeignException feignException) {
            return "HTTP " + feignException.status() + " - " + feignException.contentUTF8();
        }
        return cause.getMessage();
    }
}
