package com.muoniumplayer.core.rendering;

import io.github.humbleui.skija.BlendMode;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PaintMode;
import io.github.humbleui.skija.Path;
import io.github.humbleui.skija.PathBuilder;
import io.github.humbleui.skija.Shader;
import io.github.humbleui.types.Rect;
import io.github.humbleui.skija.PathDirection;

/** One cropped shader for up to 256 columns, with the original batched path as fallback. */
final class SpectrumFullWidth implements AutoCloseable {
    private static final boolean GPU_BARS = Boolean.parseBoolean(
            System.getProperty("muonium.performance.gpuBars", "true"));
    private final SpectrumCoverage coverage = new SpectrumCoverage();
    private final SpectrumBarPath batch = new SpectrumBarPath(true);
    private Paint paint;
    private PathBuilder builder;
    private Shader shader;
    private final float[] radius = new float[1];
    private int cachedA,cachedB;
    private float cachedX,cachedWidth,cachedBottom,cachedHeight;

    void draw(Canvas canvas,float[] bands,float width,float bottom,float maxHeight,float opacity,int a,int b) {
        draw(canvas,bands,0f,width,bottom,maxHeight,opacity,a,b,64);
    }

    void draw(Canvas canvas,float[] bands,float x,float width,float bottom,float maxHeight,
              float opacity,int a,int b,int maximumBars) {
        if(canvas==null || width<3f || maxHeight<1f || opacity<.005f || bands==null || bands.length==0) return;
        if(paint==null) paint=new Paint().setAntiAlias(true).setMode(PaintMode.FILL);
        a=0xFF000000|(a&0xFFFFFF);b=0xFF000000|(b&0xFFFFFF);
        if(shader==null || a!=cachedA || b!=cachedB || x!=cachedX || width!=cachedWidth || bottom!=cachedBottom || maxHeight!=cachedHeight) {
            paint.setShader(null);
            if(shader!=null) {shader.close();shader=null;}
            // A restrained brighter crest/darker translucent foot, multiplied by the theme/cover gradient.
            try(Shader horizontal=Shader.makeLinearGradient(x,bottom,x+width,bottom,new int[]{a,b});
                Shader vertical=Shader.makeLinearGradient(0f,bottom-maxHeight,0f,bottom,
                        new int[]{0xFFFFFFFF,0xECDDE3EB,0xB88C96A5},new float[]{0f,.42f,1f})) {
                shader=Shader.makeBlend(BlendMode.MODULATE,horizontal,vertical);
            }
            cachedA=a;cachedB=b;cachedX=x;cachedWidth=width;cachedBottom=bottom;cachedHeight=maxHeight;
        }
        int count=SpectrumVisualMath.fullBars(width,maximumBars);
        float barWidth=SpectrumVisualMath.fullBarWidth(width,count);
        canvas.save();
        // Pack every rounded bar into one path so a dense spectrum still costs one draw call.
        try {
            canvas.clipRect(Rect.makeXYWH(x,bottom-maxHeight,width,maxHeight));
            if (batch.enabled()) {
                if (GPU_BARS && coverage.draw(canvas, shader, bands, count, barWidth, x,
                        width, bottom, maxHeight, opacity)) return;
                Path ready = batch.update(bands, 0, bands.length, count, x, barWidth + 1.5f,
                        barWidth, bottom, maxHeight);
                if (ready != null) {
                    drawBars(canvas, ready, opacity);
                    return;
                }
            }
            if (builder == null) builder = new PathBuilder();
            else builder.reset();
            builder.incReserve(count * 12);
            for(int index=0;index<count;index++) {
                float value=SpectrumVisualMath.fullLevel(bands,index,count);
                if(value<.001f) continue;
                float h=Math.max(1f,value*maxHeight);
                float barX=x+index*(barWidth+1.5f);
                // Same coordinates, winding and one-radius layout as addRRect(makeXYWH(...)).
                // The native path copies the radius, so the next bar can reuse this array.
                radius[0] = Math.min(1.6f, Math.min(h,barWidth)*.25f);
                float top = bottom - h;
                PathBuilder._nAddRRect(builder._ptr, barX, top, barX + barWidth, top + h, radius,
                        PathDirection.COUNTER_CLOCKWISE.ordinal(), 0);
            }
            try(Path path=builder.snapshot()) {
                drawBars(canvas, path, opacity);
            }
        } finally {canvas.restore();}
    }
    private void drawBars(Canvas canvas, Path path, float opacity) {
        paint.setShader(shader);
        paint.setColor(0xFFFFFFFF);
        paint.setAlphaf(SpectrumVisualMath.finite01(opacity));
        canvas.drawPath(path,paint);
    }

    @Override public void close() {
        coverage.close();
        batch.close();
        if (builder != null) { builder.close(); builder = null; }
        if(paint!=null) {paint.setShader(null);paint.close();paint=null;}
        if(shader!=null) {shader.close();shader=null;}
    }
}
