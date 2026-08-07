package com.beta.loyalty.domain.enums;

public enum GeoSource {
    // Coordinates resolved automatically from the address via the geocoding service.
    AUTO,
    // Coordinates set explicitly (e.g. venue owner dragged a pin) - never silently overwritten by re-geocoding.
    MANUAL
}