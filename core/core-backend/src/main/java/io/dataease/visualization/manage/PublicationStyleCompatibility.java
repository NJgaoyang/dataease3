package io.dataease.visualization.manage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Explicit rendering defaults from historyAdaptor and setCanvasStyle.
 * Never remove arbitrary properties, material references or existing values.
 * Missing properties are equivalent only to the exact known defaults.
 */
final class PublicationStyleCompatibility {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final JsonNode DEFAULTS = defaults();

    private PublicationStyleCompatibility() {}

    private static JsonNode defaults() {
        try {
            return JSON.readTree("""
                    {
                      "light": {
                        "suspensionViewButtonAvailable": true,
                        "suspensionButtonAvailable": false,
                        "screenAdaptor": "widthFirst",
                        "dashboardAdaptor": "keepHeightAndWidth",
                        "refreshBrowserEnable": false,
                        "refreshBrowserUnit": "minute",
                        "refreshBrowserTime": 5,
                        "popupAvailable": true,
                        "popupButtonAvailable": true,
                        "dialogBackgroundColor": "#fff",
                        "dialogButton": "#020408",
                        "fontFamily": "PingFang",
                        "dashboard": {
                          "showGrid": false,
                          "matrixBase": 4,
                          "gapMode": "middle"
                        },
                        "component": {
                          "seniorStyleSetting": {
                            "linkageIconColor": "#a6a6a6",
                            "drillLayerColor": "#a6a6a6",
                            "pagerColor": "#a6a6a6",
                            "pagerSize": 14
                          },
                          "formatterItem": {
                            "type": "auto",
                            "unitLanguage": "ch",
                            "unit": 1,
                            "suffix": "",
                            "decimalCount": 2,
                            "thousandSeparator": true
                          },
                          "chartColor": {
                            "basicStyle": {
                              "colorScheme": "default",
                              "colors": [
                                "#1E90FF",
                                "#90EE90",
                                "#00CED1",
                                "#E2BD84",
                                "#7A90E0",
                                "#3BA272",
                                "#2BE7FF",
                                "#0A8ADA",
                                "#FFD700"
                              ],
                              "alpha": 100,
                              "gradient": false,
                              "mapStyle": "normal",
                              "areaBaseColor": "#FFFFFF",
                              "areaBorderColor": "#303133",
                              "gaugeStyle": "default",
                              "tableBorderColor": "#E6E7E4",
                              "tableScrollBarColor": "rgba(0, 0, 0, 0.15)",
                              "tableEmptyFontColor": "#000",
                              "zoomButtonColor": "#aaa",
                              "zoomBackground": "#fff"
                            },
                            "misc": {
                              "flowMapConfig": {
                                "lineConfig": {
                                  "mapLineAnimate": true,
                                  "mapLineGradient": false,
                                  "mapLineSourceColor": "#146C94",
                                  "mapLineTargetColor": "#576CBC"
                                }
                              },
                              "nameFontColor": "#000000",
                              "valueFontColor": "#5470c6"
                            },
                            "tableHeader": {
                              "tableHeaderBgColor": "#1E90FF",
                              "tableHeaderCornerBgColor": "#1E90FF",
                              "tableHeaderColBgColor": "#1E90FF",
                              "tableHeaderFontColor": "#000000",
                              "tableHeaderCornerFontColor": "#000000",
                              "tableHeaderColFontColor": "#000000"
                            },
                            "tableCell": {
                              "tableItemBgColor": "#FFFFFF",
                              "tableFontColor": "#000000",
                              "tableItemSubBgColor": "#1E90FF"
                            },
                            "label": {
                              "color": "#000000",
                              "fontSize": 12
                            },
                            "centerContent": {
                              "titleStyle": {
                                "color": "#000000"
                              },
                              "contentStyle": {
                                "color": "#000000"
                              },
                              "suffixStyle": {
                                "color": "#000000"
                              }
                            },
                            "tooltip": {
                              "color": "#000000",
                              "fontSize": 12,
                              "backgroundColor": "#FFFFFF"
                            }
                          }
                        }
                      },
                      "dark": {
                        "suspensionViewButtonAvailable": true,
                        "suspensionButtonAvailable": false,
                        "screenAdaptor": "widthFirst",
                        "dashboardAdaptor": "keepHeightAndWidth",
                        "refreshBrowserEnable": false,
                        "refreshBrowserUnit": "minute",
                        "refreshBrowserTime": 5,
                        "popupAvailable": true,
                        "popupButtonAvailable": true,
                        "dialogBackgroundColor": "#fff",
                        "dialogButton": "#020408",
                        "fontFamily": "PingFang",
                        "dashboard": {
                          "showGrid": false,
                          "matrixBase": 4,
                          "gapMode": "middle"
                        },
                        "component": {
                          "seniorStyleSetting": {
                            "linkageIconColor": "#a6a6a6",
                            "drillLayerColor": "#a6a6a6",
                            "pagerColor": "#a6a6a6",
                            "pagerSize": 14
                          },
                          "formatterItem": {
                            "type": "auto",
                            "unitLanguage": "ch",
                            "unit": 1,
                            "suffix": "",
                            "decimalCount": 2,
                            "thousandSeparator": true
                          },
                          "chartColor": {
                            "basicStyle": {
                              "colorScheme": "default",
                              "colors": [
                                "#1E90FF",
                                "#90EE90",
                                "#00CED1",
                                "#E2BD84",
                                "#7A90E0",
                                "#3BA272",
                                "#2BE7FF",
                                "#0A8ADA",
                                "#FFD700"
                              ],
                              "alpha": 100,
                              "gradient": false,
                              "mapStyle": "darkblue",
                              "areaBaseColor": "#5470C6",
                              "areaBorderColor": "#EBEEF5",
                              "gaugeStyle": "default",
                              "tableBorderColor": "#CCCCCC",
                              "tableScrollBarColor": "rgba(255, 255, 255, 0.5)",
                              "tableEmptyFontColor": "#fff",
                              "zoomButtonColor": "#fff",
                              "zoomBackground": "#000"
                            },
                            "misc": {
                              "flowMapConfig": {
                                "lineConfig": {
                                  "mapLineGradient": false,
                                  "mapLineSourceColor": "#146C94",
                                  "mapLineTargetColor": "#576CBC"
                                }
                              },
                              "nameFontColor": "#ffffff",
                              "valueFontColor": "#5470c6"
                            },
                            "tableHeader": {
                              "tableHeaderBgColor": "#1E90FF",
                              "tableHeaderCornerBgColor": "#1E90FF",
                              "tableHeaderColBgColor": "#1E90FF",
                              "tableHeaderFontColor": "#FFFFFF",
                              "tableHeaderCornerFontColor": "#FFFFFF",
                              "tableHeaderColFontColor": "#FFFFFF"
                            },
                            "tableCell": {
                              "tableItemBgColor": "#131E42",
                              "tableFontColor": "#ffffff",
                              "tableItemSubBgColor": "#1E90FF"
                            },
                            "label": {
                              "color": "#FFFFFF",
                              "fontSize": 12
                            },
                            "centerContent": {
                              "titleStyle": {
                                "color": "#FFFFFF"
                              },
                              "contentStyle": {
                                "color": "#FFFFFF"
                              },
                              "suffixStyle": {
                                "color": "#FFFFFF"
                              }
                            },
                            "tooltip": {
                              "color": "#FFFFFF",
                              "fontSize": 12,
                              "backgroundColor": "#5A5C62"
                            }
                          }
                        }
                      }
                    }
                    """);
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    static void normalize(ObjectNode style) {
        // Only known theme names are eligible. Unknown/imported themes retain
        // exact comparisons, including all their missing properties.
        String theme = style.path("dashboard").path("themeColor").asText();
        JsonNode defaults = DEFAULTS.get(theme);
        if (defaults instanceof ObjectNode object) fillMissing(style, object);
    }

    private static void fillMissing(ObjectNode target, ObjectNode defaults) {
        defaults.fields().forEachRemaining(entry -> {
            String key = entry.getKey();
            JsonNode existing = target.get(key);
            if (existing == null) {
                target.set(key, entry.getValue().deepCopy());
            } else if (existing instanceof ObjectNode object && entry.getValue() instanceof ObjectNode nested) {
                fillMissing(object, nested);
            }
        });
    }
}
