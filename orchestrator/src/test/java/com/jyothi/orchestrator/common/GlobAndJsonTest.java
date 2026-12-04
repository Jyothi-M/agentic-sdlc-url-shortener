package com.jyothi.orchestrator.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class GlobAndJsonTest {

    @Test
    void globs() {
        assertThat(Glob.matches("service/**", "service/a/b.java")).isTrue();
        assertThat(Glob.matches("service/**", "orchestrator/a")).isFalse();
        assertThat(Glob.matches("service/**/*.md", "service/README.md")).isTrue();
        assertThat(Glob.matches("service/**/*.md", "service/docs/x/y.md")).isTrue();
        assertThat(Glob.matches("service/**/*.md", "service/docs/y.txt")).isFalse();
        assertThat(Glob.matches("service/*.md", "service/docs/y.md")).isFalse();
        assertThat(Glob.matches("service/src/test/**", "service/src/test/A.java")).isTrue();
        assertThat(Glob.contains("service/**", "service/src/test/**")).isTrue();
        assertThat(Glob.contains("service/**", "service/../x/**")).isFalse();
        assertThat(Glob.contains("service/**", "other/**")).isFalse();
    }

    @Test
    void canonicalJsonIsIndependentOfKeyOrder() {
        String a = Json.canonical(Json.parse("{\"b\":1,\"a\":{\"y\":[2,{\"d\":1,\"c\":2}],\"x\":null}}"));
        String b = Json.canonical(Json.parse("{ \"a\": {\"x\": null, \"y\": [2, {\"c\": 2, \"d\": 1}]}, \"b\": 1 }"));
        assertThat(a).isEqualTo(b).isEqualTo("{\"a\":{\"x\":null,\"y\":[2,{\"c\":2,\"d\":1}]},\"b\":1}");
        assertThat(Json.sha256("abc")).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    void actorsAreNormalized() {
        assertThat(Actors.human(null)).isEqualTo("human:anonymous");
        assertThat(Actors.human(" alice ")).isEqualTo("human:alice");
        assertThat(Actors.human("a b<script>")).isEqualTo("human:a_b_script_");
    }
}
