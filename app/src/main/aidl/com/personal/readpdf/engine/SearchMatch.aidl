package com.personal.readpdf.engine;

// quads has eight numbers per box: upper left, upper right, lower left, lower right corner.
parcelable SearchMatch {
    int page;
    float[] quads;
    String before;
    String match;
    String after;
}
