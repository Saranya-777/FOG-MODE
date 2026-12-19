# LocalStack bootstrap script for FOG MODE (PowerShell)
# Prerequisites: Docker Desktop / WSL2 container runtime + LocalStack CLI + AWS CLI

param(
    [string]$Endpoint = "http://localhost:4566",
    [string]$Region = "ap-south-1",
    [string]$TableName = "fog-mode-table-dev",
    [string]$BucketName = "fog-mode-reports-dev"
)

Write-Host "Creating DynamoDB single-table '$TableName' in LocalStack ($Endpoint)..." -ForegroundColor Cyan
aws --endpoint-url=$Endpoint --region=$Region dynamodb create-table `
    --table-name $TableName `
    --attribute-definitions AttributeName=PK,AttributeType=S AttributeName=SK,AttributeType=S `
    --key-schema AttributeName=PK,KeyType=HASH AttributeName=SK,KeyType=RANGE `
    --billing-mode PAY_PER_REQUEST

Write-Host "Creating S3 reports bucket '$BucketName' in LocalStack..." -ForegroundColor Cyan
aws --endpoint-url=$Endpoint --region=$Region s3 mb "s3://$BucketName"

Write-Host "Listing tables to verify..." -ForegroundColor Green
aws --endpoint-url=$Endpoint --region=$Region dynamodb list-tables
