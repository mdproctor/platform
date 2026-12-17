package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.CompositionMode;
import java.util.*;

public class CascadeCollapser {

    private final CompositionGraphStore graphStore;
    private final int depthLimit;

    public CascadeCollapser(CompositionGraphStore graphStore, int depthLimit) {
        this.graphStore = Objects.requireNonNull(graphStore);
        this.depthLimit = depthLimit;
    }

    public List<CascadeEffect> collapse(String promotedIntentName, String namespace,
                                         String tenancyId, List<ComponentRef> promotedComponents) {
        if (depthLimit <= 0) return List.of();
        Set<String> promotedNames = new LinkedHashSet<>();
        for (var c : promotedComponents) promotedNames.add(c.intentName());

        Set<String> visitedCandidates = new HashSet<>();
        List<CascadeEffect> effects = new ArrayList<>();

        for (var comp : promotedComponents) {
            var parents = graphStore.findByComponent(comp.intentName(), namespace, tenancyId);
            for (var parent : parents) {
                if (!visitedCandidates.add(parent.id())) continue;
                if (parent.state() != CandidateState.ACTIVE
                    && parent.state() != CandidateState.EVALUATING
                    && parent.state() != CandidateState.PROMOTABLE) continue;

                var collapsed = tryCollapse(parent, promotedIntentName, promotedNames);
                if (collapsed == null) continue;

                String newId = graphStore.recordObservation(namespace, tenancyId, collapsed, parent.mode(), ObservationSource.SESSION_REPORTED);
                graphStore.updateState(parent.id(), CandidateState.ARCHIVED);
                effects.add(new CascadeEffect(parent.id(), newId, collapsed, true));
            }
        }
        return effects;
    }

    private List<ComponentRef> tryCollapse(CompoundCandidate parent, String promotedName,
                                            Set<String> promotedNames) {
        var components = parent.components();
        List<String> names = components.stream().map(ComponentRef::intentName).toList();
        boolean hasAll = new HashSet<>(names).containsAll(promotedNames);
        if (!hasAll) return null;

        if (parent.mode() == CompositionMode.SEQUENTIAL) {
            return collapseSequential(components, promotedName, promotedNames);
        } else {
            return collapseUnordered(components, promotedName, promotedNames);
        }
    }

    private List<ComponentRef> collapseSequential(List<ComponentRef> components,
                                                    String promotedName, Set<String> promotedNames) {
        List<String> names = components.stream().map(ComponentRef::intentName).toList();
        List<String> promotedList = new ArrayList<>(promotedNames);
        int startIdx = Collections.indexOfSubList(names, promotedList);
        if (startIdx < 0) return null;

        List<ComponentRef> result = new ArrayList<>();
        int pos = 0;
        for (int i = 0; i < components.size(); i++) {
            if (i == startIdx) {
                result.add(new ComponentRef(promotedName, pos++));
                i += promotedNames.size() - 1;
            } else {
                result.add(new ComponentRef(components.get(i).intentName(), pos++));
            }
        }
        return result;
    }

    private List<ComponentRef> collapseUnordered(List<ComponentRef> components,
                                                   String promotedName, Set<String> promotedNames) {
        List<ComponentRef> result = new ArrayList<>();
        boolean promotedAdded = false;
        int pos = 0;
        for (var comp : components) {
            if (promotedNames.contains(comp.intentName())) {
                if (!promotedAdded) {
                    result.add(new ComponentRef(promotedName, pos++));
                    promotedAdded = true;
                }
            } else {
                result.add(new ComponentRef(comp.intentName(), pos++));
            }
        }
        return promotedAdded ? result : null;
    }
}
