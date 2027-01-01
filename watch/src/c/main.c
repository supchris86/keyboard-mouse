// Keyboard & Mouse for Pebble: a remote for the computer the phone is connected to.
//
// Media mode:  Up = volume up, Select = play/pause, Down = volume down;
//              hold Up = next track, hold Down = previous track.
// Slides mode: Up = previous slide, Down = next slide, Select = Space; hold Up = Esc (end the show).
// Hold Select in either mode to switch modes. Everything is drawn by hand; no bitmaps but the menu icon.

#include <pebble.h>

enum { CMD_HELLO = 0, CMD_PLAY = 1, CMD_VOL_UP = 2, CMD_VOL_DOWN = 3, CMD_NEXT = 4, CMD_PREVIOUS = 5,
       CMD_SLIDE_NEXT = 6, CMD_SLIDE_BACK = 7, CMD_CONNECT = 8, CMD_ESC = 9, CMD_SPACE = 10 };
enum { ST_OFF = 0, ST_CONNECTING = 1, ST_ON = 2, ST_UNREACHABLE = 3, ST_NO_PHONE = 4 };

static Window *s_window;
static Layer *s_canvas;
static int s_state = ST_NO_PHONE;
static char s_name[32] = "";
static bool s_mac = false;
static bool s_slides = false;
static int s_flash = -1;         // which button's icon flashes (0 up, 1 select, 2 down)
static AppTimer *s_flash_timer;

#define GRAY COLOR_FALLBACK(GColorLightGray, GColorWhite)
#define DARK COLOR_FALLBACK(GColorDarkGray, GColorBlack)
#if defined(PBL_COLOR)
#define ACCENT GColorVividCerulean
#define ACCENT_DARK GColorCobaltBlue
#else
#define ACCENT GColorWhite
#define ACCENT_DARK GColorBlack
#endif

// ---- Talking to the phone ----

static void send_cmd(int cmd) {
  DictionaryIterator *it;
  if (app_message_outbox_begin(&it) != APP_MSG_OK) return;
  dict_write_int32(it, MESSAGE_KEY_CMD, cmd);
  app_message_outbox_send();
}

static void inbox(DictionaryIterator *it, void *ctx) {
  Tuple *t;
  int before = s_state;
  if ((t = dict_find(it, MESSAGE_KEY_STATE))) s_state = (int)t->value->int32;
  if ((t = dict_find(it, MESSAGE_KEY_NAME))) snprintf(s_name, sizeof(s_name), "%s", t->value->cstring);
  if ((t = dict_find(it, MESSAGE_KEY_OS))) s_mac = t->value->int32 == 1;
  if (before != ST_ON && s_state == ST_ON && before != ST_NO_PHONE) vibes_short_pulse();
  layer_mark_dirty(s_canvas);
}

static void outbox_failed(DictionaryIterator *it, AppMessageResult reason, void *ctx) {
  s_state = ST_NO_PHONE;
  layer_mark_dirty(s_canvas);
}

// ---- Drawing ----

static void draw_plus(GContext *ctx, GPoint c, int r) {
  graphics_fill_rect(ctx, GRect(c.x - r, c.y - 1, 2 * r + 1, 3), 0, GCornerNone);
  graphics_fill_rect(ctx, GRect(c.x - 1, c.y - r, 3, 2 * r + 1), 0, GCornerNone);
}

static void draw_minus(GContext *ctx, GPoint c, int r) {
  graphics_fill_rect(ctx, GRect(c.x - r, c.y - 1, 2 * r + 1, 3), 0, GCornerNone);
}

static void fill_triangle(GContext *ctx, GPoint a, GPoint b, GPoint d) {
  GPoint pts[3] = { a, b, d };
  GPathInfo info = { .num_points = 3, .points = pts };
  GPath *p = gpath_create(&info);
  gpath_draw_filled(ctx, p);
  gpath_destroy(p);
}

static void draw_play_pause(GContext *ctx, GPoint c) {
  fill_triangle(ctx, GPoint(c.x - 9, c.y - 7), GPoint(c.x - 9, c.y + 7), GPoint(c.x - 1, c.y));
  graphics_fill_rect(ctx, GRect(c.x + 2, c.y - 7, 3, 15), 0, GCornerNone);
  graphics_fill_rect(ctx, GRect(c.x + 7, c.y - 7, 3, 15), 0, GCornerNone);
}

static void draw_arrow(GContext *ctx, GPoint c, bool up) {
  int s = up ? -1 : 1;
  fill_triangle(ctx, GPoint(c.x - 7, c.y - 3 * s), GPoint(c.x + 7, c.y - 3 * s), GPoint(c.x, c.y + 5 * s));
}

static void draw_speaker(GContext *ctx, GPoint c, bool loud) {
  graphics_fill_rect(ctx, GRect(c.x - 12, c.y - 4, 5, 9), 0, GCornerNone);
  fill_triangle(ctx, GPoint(c.x - 8, c.y), GPoint(c.x - 2, c.y - 8), GPoint(c.x - 2, c.y + 8));
  graphics_fill_rect(ctx, GRect(c.x - 7, c.y - 4, 5, 9), 0, GCornerNone);
  graphics_context_set_stroke_width(ctx, 2);
  graphics_draw_arc(ctx, GRect(c.x - 6, c.y - 6, 12, 12), GOvalScaleModeFitCircle, DEG_TO_TRIGANGLE(45), DEG_TO_TRIGANGLE(135));
  if (loud) graphics_draw_arc(ctx, GRect(c.x - 10, c.y - 10, 20, 20), GOvalScaleModeFitCircle, DEG_TO_TRIGANGLE(45), DEG_TO_TRIGANGLE(135));
}

// A little laptop: the screen, and the base below it.
static void draw_computer(GContext *ctx, GPoint c, GColor body, GColor screen) {
  graphics_context_set_fill_color(ctx, body);
  graphics_fill_rect(ctx, GRect(c.x - 20, c.y - 15, 40, 27), 4, GCornersAll);
  graphics_fill_rect(ctx, GRect(c.x - 26, c.y + 14, 52, 5), 2, GCornersAll);
  graphics_context_set_fill_color(ctx, screen);
  graphics_fill_rect(ctx, GRect(c.x - 16, c.y - 11, 32, 19), 2, GCornersAll);
}

// One button's icon, in the rail along the right edge.
static void draw_button(GContext *ctx, int which, GPoint c) {
  bool lit = s_flash == which;
  if (lit) {
    graphics_context_set_fill_color(ctx, GColorWhite);
    graphics_fill_circle(ctx, c, 14);
    graphics_context_set_fill_color(ctx, ACCENT_DARK);
    graphics_context_set_stroke_color(ctx, ACCENT_DARK);
  } else {
    graphics_context_set_fill_color(ctx, GColorWhite);
    graphics_context_set_stroke_color(ctx, GColorWhite);
  }
  if (!s_slides) {
    if (which == 0) { draw_speaker(ctx, GPoint(c.x + 2, c.y), true); }
    else if (which == 1) draw_play_pause(ctx, c);
    else draw_speaker(ctx, GPoint(c.x + 2, c.y), false);
  } else {
    if (which == 0) draw_arrow(ctx, c, true);
    else if (which == 1) graphics_fill_rect(ctx, GRect(c.x - 7, c.y - 5, 14, 10), 2, GCornersAll);
    else draw_arrow(ctx, c, false);
  }
}

static const char *status_text(void) {
  switch (s_state) {
    case ST_ON: return "Connected";
    case ST_CONNECTING: return "Connecting…";
    case ST_UNREACHABLE: return "Can't reach it";
    case ST_OFF: return "Press any button to connect";
    default: return "Open Keyboard & Mouse on your phone";
  }
}

static void canvas_update(Layer *layer, GContext *ctx) {
  GRect b = layer_get_bounds(layer);
  graphics_context_set_fill_color(ctx, GColorBlack);
  graphics_fill_rect(ctx, b, 0, GCornerNone);

  // The button rail.
  int rail_w = PBL_IF_ROUND_ELSE(44, 34);
  GRect rail = GRect(b.size.w - rail_w, 0, rail_w, b.size.h);
  graphics_context_set_fill_color(ctx, s_state == ST_ON ? ACCENT_DARK : DARK);
#if defined(PBL_BW)
  graphics_context_set_fill_color(ctx, GColorBlack);
#endif
  graphics_fill_rect(ctx, rail, 0, GCornerNone);
#if defined(PBL_BW)
  graphics_context_set_stroke_color(ctx, GColorWhite);
  graphics_draw_line(ctx, GPoint(rail.origin.x, 0), GPoint(rail.origin.x, b.size.h));
#endif
  int rx = rail.origin.x + rail_w / 2 - PBL_IF_ROUND_ELSE(6, 0);
  draw_button(ctx, 0, GPoint(rx, PBL_IF_ROUND_ELSE(b.size.h / 2 - 48, 30)));
  draw_button(ctx, 1, GPoint(rx, b.size.h / 2));
  draw_button(ctx, 2, GPoint(rx, PBL_IF_ROUND_ELSE(b.size.h / 2 + 48, b.size.h - 30)));

  // The computer, its name, and the state.
  int w = b.size.w - rail_w;
  int left = PBL_IF_ROUND_ELSE(18, 0);
  GPoint pc = GPoint(left + (w - left) / 2, b.size.h / 2 - 34);
  draw_computer(ctx, pc, s_state == ST_ON ? ACCENT : GRAY, GColorBlack);
  if (s_state == ST_ON) {
    graphics_context_set_fill_color(ctx, ACCENT);
    if (s_slides) graphics_fill_rect(ctx, GRect(pc.x - 9, pc.y - 6, 18, 9), 1, GCornersAll);
    else draw_play_pause(ctx, GPoint(pc.x, pc.y - 2));
  }

  graphics_context_set_text_color(ctx, GColorWhite);
  const char *name = s_name[0] ? s_name : "Keyboard & Mouse";
  graphics_draw_text(ctx, name, fonts_get_system_font(FONT_KEY_GOTHIC_24_BOLD),
                     GRect(left + 2, b.size.h / 2 - 8, w - left - 4, 30), GTextOverflowModeTrailingEllipsis, GTextAlignmentCenter, NULL);
  graphics_context_set_text_color(ctx, s_state == ST_ON ? ACCENT : GRAY);
#if defined(PBL_BW)
  graphics_context_set_text_color(ctx, GColorWhite);
#endif
  graphics_draw_text(ctx, status_text(), fonts_get_system_font(FONT_KEY_GOTHIC_18),
                     GRect(left + 4, b.size.h / 2 + 20, w - left - 8, 40), GTextOverflowModeWordWrap, GTextAlignmentCenter, NULL);
  graphics_context_set_text_color(ctx, GRAY);
#if defined(PBL_BW)
  graphics_context_set_text_color(ctx, GColorWhite);
#endif
  graphics_draw_text(ctx, s_slides ? "Slides" : "Media", fonts_get_system_font(FONT_KEY_GOTHIC_14),
                     GRect(left, b.size.h - PBL_IF_ROUND_ELSE(38, 20), w - left, 18), GTextOverflowModeTrailingEllipsis, GTextAlignmentCenter, NULL);
}

// ---- Buttons ----

static void unflash(void *data) { s_flash = -1; s_flash_timer = NULL; layer_mark_dirty(s_canvas); }

static void press(int which, int cmd) {
  s_flash = which;
  if (s_flash_timer) app_timer_cancel(s_flash_timer);
  s_flash_timer = app_timer_register(180, unflash, NULL);
  layer_mark_dirty(s_canvas);
  send_cmd(cmd);
}

static void up(ClickRecognizerRef r, void *c) { press(0, s_slides ? CMD_SLIDE_BACK : CMD_VOL_UP); }
static void down(ClickRecognizerRef r, void *c) { press(2, s_slides ? CMD_SLIDE_NEXT : CMD_VOL_DOWN); }
static void select_click(ClickRecognizerRef r, void *c) { press(1, s_slides ? CMD_SPACE : CMD_PLAY); }
static void up_long(ClickRecognizerRef r, void *c) { if (s_slides) press(0, CMD_ESC); else press(0, CMD_NEXT); }
static void down_long(ClickRecognizerRef r, void *c) { if (!s_slides) press(2, CMD_PREVIOUS); }
static void select_long(ClickRecognizerRef r, void *c) {
  s_slides = !s_slides;
  persist_write_bool(1, s_slides);
  vibes_short_pulse();
  layer_mark_dirty(s_canvas);
}

static void clicks(void *ctx) {
  window_single_repeating_click_subscribe(BUTTON_ID_UP, 0, up);
  window_single_repeating_click_subscribe(BUTTON_ID_DOWN, 0, down);
  window_single_click_subscribe(BUTTON_ID_SELECT, select_click);
  window_long_click_subscribe(BUTTON_ID_UP, 600, up_long, NULL);
  window_long_click_subscribe(BUTTON_ID_DOWN, 600, down_long, NULL);
  window_long_click_subscribe(BUTTON_ID_SELECT, 600, select_long, NULL);
}

#if defined(KM_DEMO)
static int s_demo = 0;
static void demo_step(void *data) {
  s_demo++;
  s_state = ST_ON; snprintf(s_name, sizeof(s_name), "%s", "Office PC");
  s_slides = (s_demo % 2) == 0;
  s_flash = (s_demo % 3);
  layer_mark_dirty(s_canvas);
  app_timer_register(8000, demo_step, NULL);
}
#endif

// ---- Set up ----

static void window_load(Window *w) {
  Layer *root = window_get_root_layer(w);
  s_canvas = layer_create(layer_get_bounds(root));
  layer_set_update_proc(s_canvas, canvas_update);
  layer_add_child(root, s_canvas);
}

static void window_unload(Window *w) { layer_destroy(s_canvas); }

static void init(void) {
  s_slides = persist_exists(1) && persist_read_bool(1);
  s_window = window_create();
  window_set_click_config_provider(s_window, clicks);
  window_set_window_handlers(s_window, (WindowHandlers) { .load = window_load, .unload = window_unload });
  window_stack_push(s_window, true);
  app_message_register_inbox_received(inbox);
  app_message_register_outbox_failed(outbox_failed);
  app_message_open(128, 64);
#if defined(KM_DEMO)
  s_state = ST_ON; snprintf(s_name, sizeof(s_name), "%s", "Office PC");
  app_timer_register(8000, demo_step, NULL);
#else
  send_cmd(CMD_HELLO);
#endif
}

static void deinit(void) { window_destroy(s_window); }

int main(void) {
  init();
  app_event_loop();
  deinit();
}
