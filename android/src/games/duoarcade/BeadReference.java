package games.duoarcade;

import android.content.Context;
import android.graphics.Color;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

final class BeadReference {
    static final int SIZE = 96;
    final int[] palette;
    final int[] cells;

    private BeadReference(int[] palette, int[] cells) throws JSONException {
        boolean hasBeads = false;
        for (int cell : cells) {
            if (cell < 0 || cell >= palette.length) throw new JSONException("无效的豆色");
            hasBeads |= cell != 0;
        }
        if (!hasBeads) throw new JSONException("参考图没有可拼的像素");
        this.palette = palette;
        this.cells = cells;
    }

    static BeadReference starter(Context context) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                context.getAssets().open("bead-starter.json"), StandardCharsets.UTF_8))) {
            StringBuilder json = new StringBuilder();
            for (String line; (line = reader.readLine()) != null;) json.append(line);
            JSONObject object = new JSONObject(json.toString());
            JSONArray rows = object.getJSONArray("rows");
            if (object.getInt("size") != SIZE || rows.length() != SIZE) throw new JSONException("无效的参考图尺寸");
            int[] cells = new int[SIZE * SIZE];
            for (int y = 0; y < SIZE; y++) {
                String row = rows.getString(y);
                if (row.length() != SIZE) throw new JSONException("无效的参考图行");
                for (int x = 0; x < SIZE; x++) cells[y * SIZE + x] = Character.digit(row.charAt(x), 16);
            }
            return new BeadReference(parsePalette(object.getJSONArray("palette")), cells);
        } catch (IOException | JSONException e) {
            throw new IllegalStateException("无法读取内置拼豆参考图", e);
        }
    }

    static BeadReference fromJson(JSONObject object) throws JSONException {
        JSONArray target = object.getJSONArray("target");
        if (object.getInt("size") != SIZE || target.length() != SIZE * SIZE) throw new JSONException("无效的参考图尺寸");
        int[] cells = new int[target.length()];
        for (int i = 0; i < cells.length; i++) cells[i] = target.getInt(i);
        return new BeadReference(parsePalette(object.getJSONArray("palette")), cells);
    }

    private static int[] parsePalette(JSONArray values) throws JSONException {
        if (values.length() < 2 || values.length() > 24) throw new JSONException("无效的豆色表");
        int[] colors = new int[values.length()];
        for (int i = 1; i < colors.length; i++) {
            String color = values.getString(i);
            if (!color.matches("#[0-9a-fA-F]{6}")) throw new JSONException("无效的豆色");
            colors[i] = Color.parseColor(color);
        }
        return colors;
    }
}
