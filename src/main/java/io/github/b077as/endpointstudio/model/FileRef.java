package io.github.b077as.endpointstudio.model;

/** A file on the user's disk, picked with the system dialog or dropped on the window. Read only when the request is sent. */
public record FileRef(String path, String name) {}
