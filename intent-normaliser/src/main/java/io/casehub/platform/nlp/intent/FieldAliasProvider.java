package io.casehub.platform.nlp.intent;

import java.util.Map;

interface FieldAliasProvider {
    Map<String, String> aliasesFor(String namespace);
}
