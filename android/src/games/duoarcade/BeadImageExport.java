package games.duoarcade;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.IOException;
import java.io.OutputStream;

final class BeadImageExport {
    interface PngWriter {
        void write(OutputStream output) throws IOException;
    }

    static void saveToGallery(Context context, String name, PngWriter writer) throws IOException {
        ContentResolver resolver = context.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/DuoArcade");
        values.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new IOException("无法创建相册图片");
        try {
            try (OutputStream output = resolver.openOutputStream(uri)) {
                if (output == null) throw new IOException("相册图片无法写入");
                writer.write(output);
            }
            values.clear();
            values.put(MediaStore.Images.Media.IS_PENDING, 0);
            if (resolver.update(uri, values, null, null) == 0) throw new IOException("无法发布相册图片");
        } catch (IOException | RuntimeException e) {
            try { resolver.delete(uri, null, null); } catch (RuntimeException ignored) { }
            throw e;
        }
    }

    static void writeSnapshot(JSONObject artwork, OutputStream output) throws IOException {
        final int size = artwork.optInt("size");
        final JSONArray palette = artwork.optJSONArray("palette");
        final JSONArray target = artwork.optJSONArray("target");
        final JSONArray cells = artwork.optJSONArray("cells");
        if (size < 1 || size > BeadReference.SIZE || palette == null || palette.length() < 2
            || cells == null || cells.length() != size * size) throw new IOException("无法读取当前豆板");

        Bitmap image = Bitmap.createBitmap(1536, 1536, Bitmap.Config.ARGB_8888);
        try {
            int[] colors = new int[palette.length()];
            for (int i = 1; i < colors.length; i++) colors[i] = Color.parseColor(palette.getString(i));
            Canvas canvas = new Canvas(image);
            int paper = Color.rgb(250, 239, 225);
            canvas.drawColor(paper);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            float side = (image.getWidth() - 48f) / size;
            for (int i = 0; i < cells.length(); i++) {
                float x = 24f + i % size * side, y = 24f + i / size * side;
                int guide = target == null ? 0 : target.optInt(i);
                if (guide > 0 && guide < colors.length) {
                    paint.setColor(colors[guide]);
                    paint.setAlpha(72);
                    canvas.drawRect(x, y, x + side, y + side, paint);
                }
                int bead = cells.optInt(i);
                if (bead <= 0 || bead >= colors.length) continue;
                paint.setColor(colors[bead]);
                canvas.drawCircle(x + side / 2f, y + side / 2f, side * .45f, paint);
                paint.setColor(paper);
                canvas.drawCircle(x + side / 2f, y + side / 2f, side * .13f, paint);
            }
            if (!image.compress(Bitmap.CompressFormat.PNG, 100, output)) throw new IOException("无法写入快照");
        } catch (JSONException | IllegalArgumentException e) {
            throw new IOException("无法读取豆色", e);
        } finally {
            image.recycle();
        }
    }
}
