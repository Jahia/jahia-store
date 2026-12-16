package org.jahia.modules.forge.git;

import java.io.IOException;

/** Where the store keeps the copy of the store data of one module, shared by every node of a cluster. */
public interface StoreCopyStorage {

    /** The copy, or null when the store keeps none yet. */
    StoreCopy read() throws IOException;

    /** The revision of the copy the store keeps now, or null when it keeps none: a cheap read. */
    String revision() throws IOException;

    /** Replace the copy. */
    void write(StoreCopy copy) throws IOException;

    /** Drop the copy, when the store keeps one. */
    void delete() throws IOException;

    /** The status the store keeps for the module, the name of a module status; null when it keeps none. */
    default String status() throws IOException {
        return null;
    }

    /** Keep a status for the module. The store must hold a copy of the module already. */
    default void setStatus(String status) throws IOException {
        throw new IOException("This storage keeps no status");
    }
}
