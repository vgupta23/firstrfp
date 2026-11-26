package com.rfiportal.files;

import com.rfiportal.vendor.DocumentStorage;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Keeps files and database rows consistent: files written in a transaction must not outlive its rollback. */
public final class StorageCleanup {

    private StorageCleanup() {}

    /** Deletes the file unless the surrounding transaction commits (rollback, failed commit, anything else). */
    public static void deleteOnRollback(DocumentStorage storage, String path) {
        register(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    storage.delete(path);
                }
            }
        });
    }

    /** Deletes the file only once the surrounding transaction has committed. */
    public static void deleteAfterCommit(DocumentStorage storage, String path) {
        register(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                storage.delete(path);
            }
        });
    }

    private static void register(TransactionSynchronization sync) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("File cleanup must be registered inside a transaction");
        }
        TransactionSynchronizationManager.registerSynchronization(sync);
    }
}
