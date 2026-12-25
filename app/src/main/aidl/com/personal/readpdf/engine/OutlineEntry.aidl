package com.personal.readpdf.engine;

// A line of the PDF's contents list. page is -1 if the target doesn't exist.
parcelable OutlineEntry {
    String title;
    int depth;
    int page;
    float y;
}
