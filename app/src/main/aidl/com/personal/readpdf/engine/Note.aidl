package com.personal.readpdf.engine;

// A note in the PDF. [id] is its number in the file, 0 if it can't be changed. [kind] is one of the NOTE_ values.
// [quads] are the marked lines, eight numbers each, like SearchMatch; the box from left to bottom is the whole note.
// [marked] is the page's text below the mark, [changed] a time in milliseconds or 0.
parcelable Note {
    int id;
    int page;
    int kind;
    float[] quads;
    float left;
    float top;
    float right;
    float bottom;
    int colour; // 0xRRGGBB
    float opacity;
    float width; // of a line, or the size of the text in a box, in points
    float[] strokes; // x and y of all points of a drawing; empty in lists
    int[] strokeSizes; // how many points each stroke has
    String text;
    String marked;
    long changed;
}
