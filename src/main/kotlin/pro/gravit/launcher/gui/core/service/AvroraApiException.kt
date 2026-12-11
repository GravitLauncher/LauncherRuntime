package pro.gravit.launcher.gui.core.service

class AvroraApiException(val status: Int) : RuntimeException("Avrora API returned HTTP $status")
