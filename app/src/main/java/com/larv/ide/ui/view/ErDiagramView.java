package com.larv.ide.ui.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import androidx.core.content.ContextCompat;

import com.larv.ide.R;
import com.larv.ide.infrastructure.database.DatabaseSchema;

import java.util.ArrayList;
import java.util.List;

/**
 * Entity-relationship diagram: one box per table with its columns and primary
 * key marker, connected by curved lines for foreign keys.
 *
 * <p>Tables are laid out in a fixed grid that fits the view width; the view
 * reports the height it needs so it can live inside a vertical ScrollView.</p>
 */
public class ErDiagramView extends View {

    private static final int COLUMN_GAP_DP = 24;
    private static final int BOX_GAP_DP = 14;
    private static final int HEADER_DP = 22;
    private static final int ROW_DP = 15;
    private static final int PADDING_DP = 6;

    private final Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint headerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint headerTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path linePath = new Path();
    private final List<RectF> boxes = new ArrayList<>();

    private DatabaseSchema schema;

    public ErDiagramView(Context context) {
        this(context, null);
    }

    public ErDiagramView(Context context, AttributeSet attrs) {
        super(context, attrs);
        float density = getResources().getDisplayMetrics().scaledDensity;
        boxPaint.setStyle(Paint.Style.FILL);
        boxPaint.setColor(ContextCompat.getColor(context, R.color.surface_variant));
        headerPaint.setStyle(Paint.Style.FILL);
        headerPaint.setColor(ContextCompat.getColor(context, R.color.agent_accent));
        textPaint.setColor(ContextCompat.getColor(context, R.color.text_primary));
        textPaint.setTextSize(9 * density);
        headerTextPaint.setColor(Color.WHITE);
        headerTextPaint.setTextSize(10 * density);
        headerTextPaint.setFakeBoldText(true);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(1.5f * getResources().getDisplayMetrics().density);
        linePaint.setColor(ContextCompat.getColor(context, R.color.agent_accent));
    }

    public void setSchema(DatabaseSchema schema) {
        this.schema = schema;
        requestLayout();
        invalidate();
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private int columns() {
        return getWidth() >= dp(640) ? 3 : 2;
    }

    private int boxHeight(DatabaseSchema.Table table) {
        int rows = Math.max(1, table.columns.size());
        return dp(HEADER_DP + PADDING_DP * 2) + rows * dp(ROW_DP);
    }

    private void layoutBoxes(int width) {
        boxes.clear();
        if (schema == null || schema.isEmpty()) return;
        int cols = columns();
        int boxWidth = (width - dp(BOX_GAP_DP) * (cols + 1)) / cols;
        int y = dp(BOX_GAP_DP);
        int index = 0;
        while (index < schema.tables.size()) {
            int rowHeight = 0;
            for (int c = 0; c < cols && index + c < schema.tables.size(); c++) {
                rowHeight = Math.max(rowHeight, boxHeight(schema.tables.get(index + c)));
            }
            for (int c = 0; c < cols && index < schema.tables.size(); c++, index++) {
                int x = dp(BOX_GAP_DP) + c * (boxWidth + dp(BOX_GAP_DP));
                boxes.add(new RectF(x, y, x + boxWidth, y + boxHeight(schema.tables.get(index))));
            }
            y += rowHeight + dp(BOX_GAP_DP);
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        layoutBoxes(width);
        int height = dp(BOX_GAP_DP);
        if (!boxes.isEmpty()) {
            height = Math.round(boxes.get(boxes.size() - 1).bottom) + dp(BOX_GAP_DP);
        }
        int desired = schema == null || schema.isEmpty() ? dp(80) : height;
        setMeasuredDimension(width, resolveSize(desired, heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (schema == null || schema.isEmpty()) {
            textPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("No tables", getWidth() / 2f, dp(40), textPaint);
            return;
        }
        if (boxes.size() != schema.tables.size()) layoutBoxes(getWidth());

        drawForeignKeys(canvas);
        for (int i = 0; i < schema.tables.size() && i < boxes.size(); i++) {
            drawTable(canvas, schema.tables.get(i), boxes.get(i));
        }
    }

    private void drawForeignKeys(Canvas canvas) {
        for (int i = 0; i < schema.tables.size(); i++) {
            DatabaseSchema.Table table = schema.tables.get(i);
            for (DatabaseSchema.ForeignKey fk : table.foreignKeys) {
                int target = indexOf(fk.refTable);
                if (target < 0 || target == i || target >= boxes.size()) continue;
                RectF from = boxes.get(i);
                RectF to = boxes.get(target);
                float x1 = from.centerX();
                float y1 = from.centerY();
                float x2 = to.centerX();
                float y2 = to.centerY();
                linePath.reset();
                linePath.moveTo(x1, y1);
                float midY = (y1 + y2) / 2f;
                linePath.cubicTo(x1, midY, x2, midY, x2, y2);
                canvas.drawPath(linePath, linePaint);
            }
        }
    }

    private int indexOf(String tableName) {
        for (int i = 0; i < schema.tables.size(); i++) {
            if (schema.tables.get(i).name.equals(tableName)) return i;
        }
        return -1;
    }

    private void drawTable(Canvas canvas, DatabaseSchema.Table table, RectF box) {
        float radius = dp(6);
        canvas.drawRoundRect(box, radius, radius, boxPaint);
        RectF header = new RectF(box.left, box.top, box.right, box.top + dp(HEADER_DP));
        canvas.save();
        canvas.clipRect(header);
        canvas.drawRoundRect(box, radius, radius, headerPaint);
        canvas.restore();
        canvas.drawText(ellipsize(table.name, header.width() - dp(12)), box.left + dp(6),
            box.top + dp(15), headerTextPaint);

        float y = box.top + dp(HEADER_DP) + dp(ROW_DP) - dp(2);
        for (DatabaseSchema.Column column : table.columns) {
            String label = (column.primaryKey ? "\u25cf " : "") + column.name
                + (column.type.isEmpty() ? "" : "  " + column.type);
            canvas.drawText(ellipsize(label, box.width() - dp(12)), box.left + dp(6), y,
                textPaint);
            y += dp(ROW_DP);
        }
    }

    private String ellipsize(String text, float maxWidth) {
        if (text == null) return "";
        if (textPaint.measureText(text) <= maxWidth) return text;
        int end = text.length();
        while (end > 1 && textPaint.measureText(text.substring(0, end) + "\u2026") > maxWidth) {
            end--;
        }
        return text.substring(0, end) + "\u2026";
    }
}
