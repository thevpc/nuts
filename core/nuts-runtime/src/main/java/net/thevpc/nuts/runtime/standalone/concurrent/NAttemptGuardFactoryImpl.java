package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.concurrent.NAttemptGuardBuilder;
import net.thevpc.nuts.concurrent.NAttemptGuardFactory;
import net.thevpc.nuts.concurrent.NAttemptGuardStore;
import net.thevpc.nuts.util.NAssert;

public class NAttemptGuardFactoryImpl implements NAttemptGuardFactory {
    private final NAttemptGuardStore store;

    public NAttemptGuardFactoryImpl(NAttemptGuardStore store) {
        this.store = NAssert.requireNamedNonNull(store, "store");
    }

    @Override
    public NAttemptGuardBuilder ofBuilder(String id) {
        return new NAttemptGuardBuilderImpl(id, this);
    }

    @Override
    public NAttemptGuardFactory withStore(NAttemptGuardStore store) {
        if (store == this.store) {
            return this;
        }
        return new NAttemptGuardFactoryImpl(store);
    }

    @Override
    public NAttemptGuardStore store() {
        return store;
    }
}
