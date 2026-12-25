package com.personal.readpdf.engine;

// Selected text. quads has eight numbers per line, like SearchMatch. a and b belong to the two points it was
// selected with: x and y of the corner where a handle goes, then x and y of the middle of the letter.
parcelable TextPart {
    float[] quads;
    String text;
    float[] a;
    float[] b;
    boolean aIsFirst;
}
