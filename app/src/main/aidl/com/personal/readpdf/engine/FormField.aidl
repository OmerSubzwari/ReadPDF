package com.personal.readpdf.engine;

// Something to fill in. [type] is one of the FIELD_ values. A tick is on if [value] is "on"; [options] are the choices.
parcelable FormField {
    int id;
    int page;
    int type;
    float left;
    float top;
    float right;
    float bottom;
    String label;
    String value;
    String[] options;
    boolean multiline;
    boolean password;
    boolean freeText; // a choice that also takes other text
    int maxLength; // 0 if there is none
}
