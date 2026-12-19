import sys
from dotenv import load_dotenv

load_dotenv()

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware
from pydantic import BaseModel

from app.api.ai_endpoints import router as ai_router
from app.api.pipeline_routes import router as pipeline_router

app = FastAPI(
    title="StudyAI Assistant Service",
    description="Python AI Service for Document Self-Study Notes, Feynman Voice Check, Quiz Generation, and Living Dictionary",
    version="3.0.0",
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)

app.include_router(pipeline_router)
app.include_router(ai_router, prefix="/ai")
app.include_router(ai_router, prefix="/api/v1/ai")


class HealthCheckResponse(BaseModel):
    status: str
    version: str
    python_version: str
    modules_loaded: list[str]


@app.get("/health", response_model=HealthCheckResponse)
def health_check():
    return {
        "status": "ok",
        "version": "3.0.0",
        "python_version": sys.version.split()[0],
        "modules_loaded": [
            "Self-Study Document & Audio Note Synthesis (3-layer)",
            "Feynman Voice Check (Silero VAD + Gemini Multimodal ASR + Socratic Eval)",
            "Course Quiz Bank Generator (4-option MCQ)",
            "Living Dictionary Contextual Lookup",
        ],
    }


@app.get("/")
def root():
    return {
        "project": "StudyAI - AI Assistant Service v3.0",
        "health_endpoint": "/health",
        "docs_endpoint": "/docs",
    }


if __name__ == "__main__":
    import uvicorn
    uvicorn.run("main:app", host="127.0.0.1", port=8001, reload=True)
