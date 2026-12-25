package com.vulpine.mcb.core.tend;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PowerTest {
    /** The cell asked about is 0,0,0; up to two parts stand round it. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "-", value = {
        "1,0,0 | redstone_block | - | - | true",
        "1,0,0 | stone | - | - | false",
        "1,0,0 | lever[face=floor,facing=north,powered=true] | - | - | true",
        "1,0,0 | lever[face=floor,facing=north,powered=false] | - | - | false",
        "0,1,0 | redstone_torch[lit=true] | - | - | false",
        "-1,0,0 | redstone_torch[lit=true] | - | - | true",
        "0,-1,0 | redstone_torch[lit=true] | - | - | true",
        "1,0,0 | redstone_wall_torch[facing=east,lit=true] | - | - | false",
        "1,0,0 | redstone_wall_torch[facing=west,lit=true] | - | - | true",
        "1,0,0 | redstone_wire[east=side,north=none,power=9,south=none,west=side] | - | - | true",
        "1,0,0 | redstone_wire[east=none,north=side,power=9,south=side,west=none] | - | - | false",
        "1,0,0 | redstone_wire[east=side,north=none,power=0,south=none,west=side] | - | - | false",
        "0,1,0 | redstone_wire[east=none,north=side,power=3,south=side,west=none] | - | - | true",
        "0,-1,0 | redstone_wire[east=side,north=side,power=3,south=side,west=side] | - | - | false",
        "1,0,0 | repeater[facing=east,powered=true] | - | - | true",
        "1,0,0 | repeater[facing=west,powered=true] | - | - | false",
        "0,0,1 | observer[facing=south,powered=true] | - | - | true",
        "0,0,1 | target[power=4] | - | - | true",
        "1,0,0 | stone | 2,0,0 | lever[face=wall,facing=east,powered=true] | true",
        "1,0,0 | stone | 2,0,0 | lever[face=wall,facing=west,powered=true] | false",
        "1,0,0 | stone | 1,1,0 | stone_pressure_plate[powered=true] | true",
        "1,0,0 | stone | 1,-1,0 | lever[face=ceiling,facing=west,powered=true] | true",
        "1,0,0 | stone | 1,0,1 | stone_button[face=wall,facing=south,powered=true] | true",
        "1,0,0 | stone | 1,0,-1 | stone_button[face=wall,facing=north,powered=true] | true",
        "1,0,0 | stone | 1,-1,0 | redstone_torch[lit=true] | true",
        "1,0,0 | stone | 1,1,0 | redstone_torch[lit=true] | false",
        "1,0,0 | stone | 1,1,0 | redstone_wire[east=side,north=none,power=2,south=none,west=side] | true",
        "1,0,0 | glass | 1,1,0 | redstone_wire[east=side,north=none,power=2,south=none,west=side] | false",
    })
    void reaches(String at, String state, String behind, String other, boolean power) {
        Map<Cell, String> world = new HashMap<>();
        world.put(cell(at), "minecraft:" + state);
        if (behind != null) world.put(cell(behind), "minecraft:" + other);
        assertEquals(power, Power.reaches(new Cell(0, 0, 0), world::get, s -> s.equals("minecraft:stone") || s.equals("minecraft:glass")));
    }

    private static Cell cell(String text) {
        String[] n = text.trim().split(",");
        return new Cell(Integer.parseInt(n[0]), Integer.parseInt(n[1]), Integer.parseInt(n[2]));
    }
}
