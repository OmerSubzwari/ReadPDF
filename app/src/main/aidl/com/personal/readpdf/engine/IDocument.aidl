package com.personal.readpdf.engine;

import android.graphics.Bitmap;
import android.os.ParcelFileDescriptor;
import com.personal.readpdf.engine.FormField;
import com.personal.readpdf.engine.Note;
import com.personal.readpdf.engine.OutlineEntry;
import com.personal.readpdf.engine.PageLink;
import com.personal.readpdf.engine.SearchMatch;
import com.personal.readpdf.engine.TextPart;

// One open PDF. Positions are points from the top-left corner of the page as drawn.
interface IDocument {
    float[] pageSizes(); // width and height of every page: w0, h0, w1, h1, ...
    Bitmap renderPage(int request, int page, int widthPx);
    // A part of the page drawn at [scale] pixels per point; left/top are in those pixels
    Bitmap renderRegion(int request, int page, float scale, int left, int top, int width, int height);
    float[] contentBox(int page); // where something is printed: left, top, right, bottom as a share of the page
    List<OutlineEntry> outline(int from); // up to 500 entries, because one answer can't be larger than 1 MB
    boolean hasText(int page);
    List<SearchMatch> search(int page, String query); // up to 501, ignoring case and accents
    List<PageLink> links(int page);
    boolean canCopy();
    // The text between two points; mode 0 takes letters, 1 whole words. Null if the page has no text
    @nullable TextPart select(int page, float ax, float ay, float bx, float by, int mode);
    // The lines of a text in a part of the page, eight numbers for each, or nothing if it isn't there. If it is there more than once, the one after that share of the text is meant
    float[] locate(int page, float left, float top, float right, float bottom, String words, float share);
    boolean canAnnotate(); // what the author allows
    boolean isSigned(); // has a certificate signature, which changes make invalid
    List<Note> notes(int page); // up to 500, with only the beginning of long texts
    Note note(int page, int id); // one note, complete
    Note addNote(in Note note); // gives it back with its id
    Note addPicture(in Note note, in Bitmap picture); // fills the box of the note
    void changeNote(in Note note); // everything but its kind and the marked lines
    void removeNote(int page, int id);
    void putNoteBack(int page, int id); // one that was removed since the PDF was opened
    boolean canFill();
    List<FormField> fields(int page); // only the ones that can be filled in, up to 500
    String fieldValue(int page, int id); // all of it; lists only have the beginning of long ones
    int setField(int page, int id, String value); // gives a number for undoing it, 0 if nothing changed; throws if it doesn't fit
    void undoField(int change);
    void redoField(int change);
    boolean canArrange(); // what the author allows with pages
    // Makes this PDF a list of pages: page pages[n] of PDF sources[n], turned by turns[n] degrees. PDF 0 is this one, 1 the
    // first of the others. If not whole, attachments and the like are left out. Only for copies; save it and close it.
    // Gives the number of pages: fewer than asked for if a damaged PDF says it has more than there are.
    int arrange(in int[] sources, in int[] pages, in int[] turns, in ParcelFileDescriptor[] others, boolean whole);
    // Writes what is on the page, see PageContent. Pictures take most of the time
    void readPage(int page, boolean pictures, in ParcelFileDescriptor to);
    void lockNotes(); // makes all notes and fields part of the pages; only for copies
    void save(in ParcelFileDescriptor to); // writes a complete new PDF; the open one stays as it is
    oneway void cancel(int request); // stops that drawing, which then fails
    oneway void close();
}
