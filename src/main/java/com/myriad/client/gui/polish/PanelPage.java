package com.myriad.client.gui.polish;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/** The newest read wins. A retained parent screen must not publish a pre-reload page on return. */
public final class PanelPage<T> implements AutoCloseable {
    private CompletableFuture<T> loading;

    public void load(CompletableFuture<T> request, Executor client, Consumer<T> display, Consumer<Throwable> failed) {
        close();
        loading = request;
        request.whenCompleteAsync((value, failure) -> {
            if (loading != request) return;
            loading = null;
            if (failure == null) display.accept(value);
            else failed.accept(failure);
        }, client);
    }

    public boolean loading() { return loading != null; }

    @Override public void close() {
        var previous = loading;
        loading = null;
        if (previous != null) previous.cancel(false);
    }
}
