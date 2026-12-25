package com.personal.readpdf.engine;

// A link and the area to tap. address is null for links inside the PDF; page is -1 if there is no such page.
parcelable PageLink {
    float left;
    float top;
    float right;
    float bottom;
    int page;
    float y;
    @nullable String address;
}
