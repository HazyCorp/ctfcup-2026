package ctf.waterchip.station;

import ctf.waterchip.ApiTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class StationApiTest extends ApiTestSupport {

    @Test
    void createListAndCard() throws Exception {
        TestOperator owner = newOperator();
        long stationId = createStation(owner.token());

        getJson(owner.token(), "/api/stations/" + stationId);
        mvc.perform(get("/api/stations/" + stationId)
                        .header("Authorization", "Bearer " + owner.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(stationId))
                .andExpect(jsonPath("$.owner.callsign").value(owner.callsign()))
                .andExpect(jsonPath("$.intakeType").value("GROUNDWATER"))
                .andExpect(jsonPath("$.chips").isArray());

        mvc.perform(get("/api/stations").header("Authorization", "Bearer " + owner.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());

        mvc.perform(get("/api/stations"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void cardIsPublicForOtherOperators() throws Exception {
        TestOperator owner = newOperator();
        TestOperator stranger = newOperator();
        long stationId = createStation(owner.token());

        mvc.perform(get("/api/stations/" + stationId)
                        .header("Authorization", "Bearer " + stranger.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.owner.callsign").value(owner.callsign()));
    }

    @Test
    void patchByOwnerAndStranger() throws Exception {
        TestOperator owner = newOperator();
        TestOperator stranger = newOperator();
        long stationId = createStation(owner.token());

        mvc.perform(patch("/api/stations/" + stationId)
                        .header("Authorization", "Bearer " + owner.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Renamed Station\",\"reservoirCapacityLiters\":777}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Renamed Station"))
                .andExpect(jsonPath("$.reservoirCapacityLiters").value(777));

        mvc.perform(patch("/api/stations/" + stationId)
                        .header("Authorization", "Bearer " + stranger.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Hijacked\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("STATION_NOT_FOUND"));

        mvc.perform(patch("/api/stations/99999999")
                        .header("Authorization", "Bearer " + owner.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Nowhere\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("STATION_NOT_FOUND"));
    }

    @Test
    void regionLengthBoundary() throws Exception {
        TestOperator owner = newOperator();
        String maxRegion = "R".repeat(512);
        String tooLongRegion = "R".repeat(513);

        mvc.perform(post("/api/stations")
                        .header("Authorization", "Bearer " + owner.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"S\",\"region\":\"" + maxRegion + "\",\"intakeType\":\"SURFACE\","
                                + "\"reservoirCapacityLiters\":100}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.region").value(maxRegion));

        mvc.perform(post("/api/stations")
                        .header("Authorization", "Bearer " + owner.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"S\",\"region\":\"" + tooLongRegion + "\",\"intakeType\":\"SURFACE\","
                                + "\"reservoirCapacityLiters\":100}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void validationRejectsBadPayloads() throws Exception {
        TestOperator owner = newOperator();
        mvc.perform(post("/api/stations")
                        .header("Authorization", "Bearer " + owner.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\",\"region\":\"Zone\",\"intakeType\":\"SURFACE\","
                                + "\"reservoirCapacityLiters\":100}"))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/stations")
                        .header("Authorization", "Bearer " + owner.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"S\",\"region\":\"Zone\",\"intakeType\":\"OCEAN\","
                                + "\"reservoirCapacityLiters\":100}"))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/stations")
                        .header("Authorization", "Bearer " + owner.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"S\",\"region\":\"Zone\",\"intakeType\":\"SURFACE\","
                                + "\"reservoirCapacityLiters\":0}"))
                .andExpect(status().isBadRequest());
    }
}
