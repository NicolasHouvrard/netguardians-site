package com.logicielpourtous.site.features.supplier.ingram;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.TypeAdapter;
import com.google.gson.TypeAdapterFactory;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;

/**
 * Configuration Gson des echanges avec l'API Ingram Micro.
 *
 * <ul>
 *   <li>Champs JSON inconnus : ignores (comportement natif de Gson ; l'ancien SDK les rejetait
 *       et necessitait une fabrique « tolerante » pour les retirer).</li>
 *   <li>Champ de type inattendu dans un objet Ingram : le champ est ignore (laisse a null) au lieu
 *       de faire echouer toute la reponse, comme le faisait la fabrique tolerante de l'ancien SDK.</li>
 *   <li>{@link LocalDate} lu et ecrit au format ISO.</li>
 * </ul>
 * Les valeurs nulles ne sont pas serialisees (comme le SDK).
 */
public final class IngramJson {

    private static final Logger log = LoggerFactory.getLogger(IngramJson.class);

    public static final Gson GSON = new GsonBuilder()
            .registerTypeAdapterFactory(new ChampsMalTypesIgnoresFactory())
            .registerTypeAdapter(LocalDate.class, new LocalDateTypeAdapter())
            .create();

    private IngramJson() {
    }

    static final class LocalDateTypeAdapter extends TypeAdapter<LocalDate> {
        @Override
        public void write(JsonWriter out, LocalDate value) throws IOException {
            if (value == null) out.nullValue();
            else out.value(value.toString());
        }

        @Override
        public LocalDate read(JsonReader in) throws IOException {
            if (in.peek() == JsonToken.NULL) {
                in.nextNull();
                return null;
            }
            return LocalDate.parse(in.nextString());
        }
    }

    /**
     * Pour les seuls modeles de ce package : si la lecture d'un objet echoue a cause d'un champ
     * mal type, retire le ou les champs fautifs puis relit l'objet. Les objets imbriques passent
     * eux aussi par cette fabrique, l'erreur est donc traitee au niveau le plus proche.
     */
    static final class ChampsMalTypesIgnoresFactory implements TypeAdapterFactory {
        @Override
        public <T> TypeAdapter<T> create(Gson gson, TypeToken<T> type) {
            Class<? super T> brut = type.getRawType();
            if (!brut.getPackageName().equals(IngramJson.class.getPackageName())) {
                return null;
            }
            TypeAdapter<T> delegate = gson.getDelegateAdapter(this, type);
            return new TypeAdapter<T>() {
                @Override
                public void write(JsonWriter out, T value) throws IOException {
                    delegate.write(out, value);
                }

                @Override
                public T read(JsonReader in) throws IOException {
                    JsonElement tree = JsonParser.parseReader(in);
                    if (!tree.isJsonObject()) {
                        return delegate.fromJsonTree(tree);
                    }
                    JsonObject obj = tree.getAsJsonObject();
                    try {
                        return delegate.fromJsonTree(obj);
                    } catch (RuntimeException e) {
                        JsonObject nettoye = obj.deepCopy();
                        for (String cle : new ArrayList<>(nettoye.keySet())) {
                            JsonObject seul = new JsonObject();
                            seul.add(cle, nettoye.get(cle));
                            try {
                                delegate.fromJsonTree(seul);
                            } catch (RuntimeException champ) {
                                log.debug("Ingram : champ '{}' de {} ignore ({})",
                                        cle, brut.getSimpleName(), champ.getMessage());
                                nettoye.remove(cle);
                            }
                        }
                        return delegate.fromJsonTree(nettoye);
                    }
                }
            };
        }
    }
}
