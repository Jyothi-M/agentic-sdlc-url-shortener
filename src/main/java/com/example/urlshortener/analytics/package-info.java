/**
 * Analytics feature: recording click events and exposing per-link click statistics.
 * Owns the {@code click_event} table. Stores only hashed client IPs, never raw IPs.
 */
package com.example.urlshortener.analytics;
