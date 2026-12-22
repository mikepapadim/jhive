package io.github.mikepapadim.jhive.web;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;

import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@QuarkusTest
class PageTest {

    @ParameterizedTest
    @ValueSource(strings = {"/", "/hive.js", "/hive.css", "/render.js"})
    void browsersAskWhetherAFileHasChanged(String path) {
        var response = given().get(path).then().statusCode(200).header("Cache-Control", is("no-cache")).extract();
        given().header("If-Modified-Since", response.header("Last-Modified")).get(path).then().statusCode(304);
    }
}
