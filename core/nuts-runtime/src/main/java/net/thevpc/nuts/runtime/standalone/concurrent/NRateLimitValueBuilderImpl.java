package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.util.NIllegalArgumentException;
import net.thevpc.nuts.concurrent.*;
import net.thevpc.nuts.util.NBlankable;
import net.thevpc.nuts.collections.NCollectionDiff;
import net.thevpc.nuts.collections.NCollectionDiffChange;
import net.thevpc.nuts.text.NMsg;

import java.util.*;

public class NRateLimitValueBuilderImpl implements NRateLimitValueBuilder {
    String id;
    NRateLimitRuleBuilderImpl lastRule;
    List<NRateLimitRuleBuilderImpl> rules = new ArrayList<>();
    private NRateLimitValueFactoryImpl factory;

    public NRateLimitValueBuilderImpl(String id, NRateLimitValueFactoryImpl factory) {
        this.id = id;
        this.factory = factory;
    }

    @Override
    public NRateLimitValueBuilder id(String id) {
        this.id = id;
        return this;
    }

    @Override
    public NRateLimitValue build() {
        NRateLimitRuleBuilderImpl[] currRules = rules();
        if(currRules.length==0){
            throw new NIllegalArgumentException(NMsg.ofC("missing rules"));
        }
        {
            Set<String> visited=new HashSet<>();
            for (NRateLimitRuleBuilderImpl c : currRules) {
                String cid = c.getId();
                if(!NBlankable.isBlank(cid)){
                    if(!visited.add(cid)){
                        throw new  NIllegalArgumentException(NMsg.ofC("duplicate rule id %s for %s", cid, id));
                    }
                }
            }
        }
        {
            Set<String> visited=new HashSet<>();
            int index=1;
            for (NRateLimitRuleBuilderImpl c : currRules) {
                String cid = c.getId();
                if(NBlankable.isBlank(cid)){
                    while(true){
                        String cid2 = "rule-"+index;
                        if(visited.add(cid2)){
                           c.setId(cid2);
                           break;
                        }else{
                            index++;
                        }
                    }
                }else if(!visited.add(cid)){
                    throw new  NIllegalArgumentException(NMsg.ofC("duplicate rule id %s for %s", cid, id));
                }
            }
        }
        NRateLimitValueModel newModel = new NRateLimitValueModel(
                id, 0,
                Arrays.stream(currRules).map(x -> new NRateLimitRuleModel(x.getId(),
                        x.getStrategy(),
                        x.getMax(), x.getDuration()==null?0:x.getDuration().toMillis(), 0, x.getStartDate()==null?0:x.getStartDate().toEpochMilli(),
                        new byte[0])).toArray(NRateLimitRuleModel[]::new)
        );
        // CAS loop: another node may create or consume concurrently; a plain save here would
        // overwrite its tokens with the (stale) state read below
        final NRateLimitValueModel requested = newModel;
        for (int attempt = 0; ; attempt++) {
            NRateLimitValueModel old = factory.load(requested.id());
            NRateLimitValueModel merged = merge(requested, old);
            if (factory.store().compareAndSave(merged, old == null ? 0 : old.version())) {
                return new NRateLimitValueImpl(merged, factory);
            }
            if (attempt + 1 >= NConcurrentCas.DEFAULT_ATTEMPTS * 10 || !NConcurrentCas.backoff(attempt)) {
                throw new NIllegalArgumentException(NMsg.ofC("rate limit %s: could not store its configuration after %s attempts (concurrent updates)", requested.id(), attempt + 1));
            }
        }
    }

    private static NRateLimitValueModel merge(NRateLimitValueModel newModel, NRateLimitValueModel old) {
        if (old == null) {
            return newModel;
        } else {
            List<NRateLimitRuleModel> okkay = new ArrayList<>();
            for (NCollectionDiffChange<NRateLimitRuleModel> d : NCollectionDiff.diffList(Arrays.asList(old.rules()), Arrays.asList(newModel.rules()), m -> m.id())) {
                switch (d.mode()) {
                    case ADDED: {
                        okkay.add(d.newValue());
                        break;
                    }
                    case REMOVED: {
                        break;
                    }
                    case CHANGED: {
                        okkay.add(new NRateLimitRuleModel(
                                d.newValue().id(),
                                d.newValue().strategy(),
                                d.newValue().capacity(),
                                d.newValue().duration(),
                                Math.min(d.oldValue().available(), d.newValue().capacity()),
                                d.oldValue().lastRefill(),
                                d.oldValue().config()
                        ));
                        break;
                    }
                    case UNCHANGED: {
                        okkay.add(d.oldValue());
                    }
                }
            }
            return new NRateLimitValueModel(newModel.id(), old.lastAccess(), okkay.toArray(new NRateLimitRuleModel[0]));
        }
    }

    @Override
    public NRateLimitRuleBuilder withLimit(String limitId) {
        return lastRule = new NRateLimitRuleBuilderImpl(limitId, this);
    }


    private NRateLimitRuleBuilderImpl[] rules() {
        if (lastRule == null) {
            return rules.toArray(new NRateLimitRuleBuilderImpl[0]);
        }
        NRateLimitRuleBuilderImpl[] arr = Arrays.copyOf(
                rules.toArray(new NRateLimitRuleBuilderImpl[0]),
                rules.size() + 1
        );
        arr[arr.length - 1] = lastRule;
        return arr;
    }
}
