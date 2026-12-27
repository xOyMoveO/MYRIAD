package com.myriad.client.gui.astral;

/** Logical GUI units. Keep the right edge of the illustration visible on narrow displays. */
public record TitleLayout(int left,int top,int width,int height,int stride,int toolbar,int logoWidth,int logoY) {
    public static TitleLayout of(int w,int h) {
        int bh=Math.clamp(Math.round(h/15f),14,Math.max(14,(h-50)/7));
        int gap=Math.max(2,Math.round(h/68f));
        int toolbar=Math.clamp(h/20,14,40);
        int bw=Math.min((int)(w*.365),Math.max(108,Math.round(h*.426f)));
        int x=Math.max(6,Math.min(w/14,Math.round(h*.123f)));
        int y=Math.min(Math.round(h*.409f),h-(bh+gap)*7-toolbar-toolbar/4-2);
        int logo=Math.min((y-5)*4/3,Math.round(bw*1.06f));
        return new TitleLayout(x,y,bw,bh,bh+gap,toolbar,logo,(y-logo*3/4)/2);
    }
    public int y(int row) { return top+row*stride; }
    public int logoX() { return left+(width-logoWidth)/2; }
}
