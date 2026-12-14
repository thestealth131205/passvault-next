package de.letheapp.passvaultnext.api;

import com.jakewharton.retrofit2.converter.kotlinx.serialization.KotlinSerializationConverterFactory;
import kotlinx.serialization.StringFormat;
import okhttp3.MediaType;
import retrofit2.Converter;

/**
 * Java-Zwischenschicht für {@code com.jakewharton.retrofit:retrofit2-kotlinx-serialization-converter:1.0.0}.
 * Der veröffentlichte Jar dieser Version trägt Kotlin-Metadaten, die der Kotlin-2.0-Compiler beim
 * direkten Import nicht auflöst ("Unresolved reference"), obwohl die Klasse per Java-Interop
 * (javac) ganz normal sichtbar ist. Dieser Wrapper existiert nur, um die Bibliothek aus Kotlin
 * heraus nutzbar zu machen, ohne den JSON-Converter selbst neu zu implementieren.
 */
public final class JsonConverterFactorySupport {
    private JsonConverterFactorySupport() {
    }

    public static Converter.Factory create(StringFormat format, MediaType contentType) {
        return KotlinSerializationConverterFactory.create(format, contentType);
    }
}
