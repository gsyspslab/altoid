package com.altoid.model;

public enum ChangeOperation {
    CREATE,
    UPDATE,
    DELETE,
    OTHER;

    public static ChangeOperation fromSdkEventType(String eventTypeName) {
        if (eventTypeName == null) {
            return OTHER;
        }
        switch (eventTypeName) {
            case "ObjectCreated":
                return CREATE;
            case "ObjectUpdated":
                return UPDATE;
            case "ObjectDeleted":
                return DELETE;
            default:
                return OTHER;
        }
    }
}